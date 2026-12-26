(ns plamo-2-translator.plamo-2-translator-test
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is run-tests testing]]
            [plamo-2-translator.plamo-2-translator :as translator])
  (:import (java.io BufferedReader InputStreamReader IOException StringReader StringWriter)
           (java.net InetAddress ServerSocket)))

(defn- invoke [entry args input post]
  (let [stdout (StringWriter.)
        stderr (StringWriter.)]
    (binding [*in* (StringReader. input)
              *out* stdout
              *err* stderr]
      (with-redefs [http/post post]
        {:status (entry args)
         :stdout (str stdout)
         :stderr (str stderr)}))))

(defn- recording-reader [lines closed? before-read]
  (let [remaining (atom (seq lines))]
    (proxy [BufferedReader] [(StringReader. "")]
      (readLine []
        (before-read)
        (let [line (first @remaining)]
          (swap! remaining next)
          line))
      (close []
        (reset! closed? true)
        (proxy-super close)))))

(defn- content-line [text]
  (str "data: " (json/write-str {:choices [{:delta {:content text}}]})))

(defn- should-not-post [& _]
  (throw (AssertionError. "Unexpected HTTP request")))

(deftest legacy-entry-point-streams-only-content
  (let [closed? (atom false)
        reads (atom [])
        calls (atom [])
        reader (recording-reader
                [": heartbeat" "id: 1"
                 "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}"
                 ""
                 (content-line "こんにちは")
                 "data:{\"choices\":[{\"delta\":{\"content\":\" ！\"}}]}   "
                 "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}"
                 "data: {\"choices\":[],\"usage\":{\"total_tokens\":10}}"
                 "data: [DONE]  "
                 "data: unexpected-content-after-done"]
                closed? #(swap! reads conj (str *out*)))
        input "Hello!\n\nGood morning."
        result (invoke (partial apply translator/-main) ["https://translator.example/service/"] input
                       (fn [url opts]
                         (swap! calls conj [url opts])
                         {:status 200 :body reader}))
        [[url opts]] @calls
        request (json/read-str (:body opts))]
    (is (= {:status nil :stdout "こんにちは ！" :stderr ""} result))
    (is (= "こんにちは" (nth @reads 5)))
    (is (= 9 (count @reads)) "Read no events after DONE")
    (is @closed?)
    (is (= 1 (count @calls)))
    (is (= "https://translator.example/service/v1/chat/completions" url))
    (is (= "text/event-stream" (get-in opts [:headers "Accept"])))
    (is (true? (get request "stream")))
    (is (= ["<|plamo:op|>"] (get request "stop")))
    (is (= "system" (get-in request ["messages" 0 "role"])))
    (is (= {"role" "user" "content" input} (get-in request ["messages" 1])))
    (is (not (contains? request "model")))))

(deftest server-and-model-options
  (doseq [[args expected-url expected-model]
          [[[] "http://localhost:8080/v1/chat/completions" nil]
           [["https://translator.example/a//b///"]
            "https://translator.example/a//b/v1/chat/completions" nil]
           [["-s" "http://[::1]:8080/path/" "-m" "local/plamo"]
            "http://[::1]:8080/path/v1/chat/completions" "local/plamo"]
           [["--server=https://translator.example" "--model=plamo"]
            "https://translator.example/v1/chat/completions" "plamo"]
           [["https://translator.example" "--model" "plamo"]
            "https://translator.example/v1/chat/completions" "plamo"]]]
    (testing (pr-str args)
      (let [calls (atom [])
            result (invoke #'translator/run-cli args "Hello"
                           (fn [url opts]
                             (swap! calls conj [url (get (json/read-str (:body opts)) "model")])
                             {:status 200 :body (BufferedReader. (StringReader. (content-line "こんにちは")))}))]
        (is (= [[expected-url expected-model]] @calls))
        (is (= {:status 0 :stdout "こんにちは" :stderr ""} result))))))

(deftest help-and-empty-input-do-not-call-the-server
  (let [help (invoke (partial apply translator/-main) ["--help"] "" should-not-post)]
    (is (str/starts-with? (:stdout help) "Usage:"))
    (is (str/includes? (:stdout help) "--model"))
    (is (empty? (:stderr help))))
  (doseq [input ["" " \t\n"]]
    (is (= {:status 0 :stdout "" :stderr ""}
           (invoke #'translator/run-cli [] input should-not-post)))))

(deftest invalid-arguments-are-rejected
  (doseq [args [["-s"] ["--unknown"] ["--model"] ["--model" " "]
                ["https://"] ["file:///not-a-server"] ["http://a:65536"]
                ["http://a/path?x=y"] ["http://a/path#section"]
                ["-s" "https://bad-user:bad-password@example.test"]
                ["http://a" "http://b"] ["-s" "http://a" "http://b"]]]
    (testing (if (some #(str/includes? % "bad-password") args) "URL with credentials" (pr-str args))
      (let [{:keys [status stdout stderr]} (invoke #'translator/run-cli args "Hello" should-not-post)]
        (is (= 1 status))
        (is (empty? stdout))
        (is (not (str/blank? stderr)))
        (is (not (str/includes? stderr "bad-password")))))))

(deftest failed-responses-close-the-reader-and-keep-stdout-clean
  (doseq [[status lines expected]
          [[503 ["private response fixture"] "HTTP 503"]
           [200 ["data: invalid private response fixture"] "Invalid JSON"]
           [200 ["data: {} {}"] "Invalid JSON"]
           [200 ["data: null"] "Invalid event"]
           [200 ["data: {\"choices\":123}"] "Invalid choices"]
           [200 ["data: {\"choices\":123}" "data: [DONE]"] "Invalid choices"]
           [200 ["data: {\"error\":{\"message\":\"private response fixture\"}}"]
            "reported an error"]
           [200 ["data: {\"choices\":[{\"delta\":{\"content\":1}}]}"] "Invalid content"]
           [200 ["<html>private response fixture</html>"] "no translation events"]]]
    (let [closed? (atom false)
          reader (recording-reader lines closed? (constantly nil))
          reply (invoke #'translator/run-cli [] "Hello" (fn [& _] {:status status :body reader}))]
      (is (= 1 (:status reply)))
      (is (empty? (:stdout reply)))
      (is (str/includes? (:stderr reply) expected))
      (is (not (str/includes? (:stderr reply) "private response fixture")))
      (is @closed?))))

(deftest connection-and-read-errors-have-actionable-messages
  (testing "transport failure"
    (let [post (fn [& _] (throw (IOException. "private transport fixture")))]
      (is (= {:status 1 :stdout "" :stderr "Could not reach the translation server.\n"}
             (invoke #'translator/run-cli [] "Hello" post)))))
  (testing "read failure after a partial translation"
    (let [reads (atom 0)
          closed? (atom false)
          reader (recording-reader [(content-line "こんにちは")] closed?
                                   #(when (> (swap! reads inc) 1)
                                      (throw (IOException. "private transport fixture"))))
          reply (invoke #'translator/run-cli [] "Hello" (fn [& _] {:status 200 :body reader}))]
      (is (= {:status 1 :stdout "こんにちは"
              :stderr "Could not read the translation input or response.\n"}
             reply))
      (is @closed?)))
  (testing "missing response body"
    (is (= {:status 1 :stdout "" :stderr "The server returned no translation events.\n"}
           (invoke #'translator/run-cli [] "Hello" (fn [& _] {:status 200}))))))

(defn- start-daemon! [f]
  (doto (Thread. ^Runnable f)
    (.setDaemon true)
    (.start)))

(defn- invoke-with-open-response
  "Run the CLI against a loopback server that sends one chunk and then keeps the
  chunked response open. Return ::timeout if the CLI does not finish."
  [status-line chunk]
  (with-open [server (ServerSocket. 0 1 (InetAddress/getByName "127.0.0.1"))]
    (let [done (promise)
          result (promise)
          url (str "http://127.0.0.1:" (.getLocalPort server))]
      (start-daemon!
       (fn []
         (with-open [socket (.accept server)]
           (let [reader (BufferedReader. (InputStreamReader. (.getInputStream socket) "UTF-8"))
                 headers (doall (take-while seq (line-seq reader)))
                 length (some #(some-> (re-matches #"(?i)content-length: (\d+)" %) second parse-long)
                              headers)
                 body (.getBytes ^String chunk "UTF-8")]
             (dotimes [_ length]
               (.read reader))
             (doto (.getOutputStream socket)
               (.write (.getBytes (str "HTTP/1.1 " status-line "\r\n"
                                       "Content-Type: text/event-stream\r\n"
                                       "Transfer-Encoding: chunked\r\n\r\n"
                                       (Long/toHexString (alength body)) "\r\n")
                                  "UTF-8"))
               (.write body)
               (.write (.getBytes "\r\n" "UTF-8"))
               (.flush))
             @done))))
      (start-daemon!
       #(deliver result (invoke #'translator/run-cli [url] "Hello" http/post)))
      (try
        (deref result 10000 ::timeout)
        (finally
          (deliver done true))))))

(deftest finished-requests-do-not-wait-for-the-server-to-end-the-response
  (doseq [[status-line chunk expected]
          [["200 OK" (str (content-line "こんにちは") "\n\ndata: [DONE]\n\n")
            {:status 0 :stdout "こんにちは" :stderr ""}]
           ["200 OK" "data: {\"error\":{\"message\":\"private response fixture\"}}\n\n"
            {:status 1 :stdout ""
             :stderr "The server reported an error in the translation stream.\n"}]
           ["503 Service Unavailable" "private response fixture"
            {:status 1 :stdout "" :stderr "Translation server returned HTTP 503.\n"}]]]
    (testing (str status-line " " (pr-str chunk))
      (is (= expected (invoke-with-open-response status-line chunk))))))

(defn -main [& _]
  (let [{:keys [fail error]} (run-tests 'plamo-2-translator.plamo-2-translator-test)]
    (when (pos? (+ fail error))
      (System/exit 1))))
