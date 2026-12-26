(ns plamo-2-translator.plamo-2-translator
  (:require [clj-http.client :as http]
            [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.tools.cli :refer [parse-opts]])
  (:import (java.io Closeable IOException)
           (java.net URI URISyntaxException)
           (org.apache.http.client.methods HttpUriRequest))
  (:gen-class))

(def ^:private default-server "http://localhost:8080")

(defn- server-url? [^String value]
  (try
    (let [uri (URI. value)]
      (and (#{"http" "https"} (some-> (.getScheme uri) str/lower-case))
           (.getHost uri)
           (<= -1 (.getPort uri) 65535)
           (nil? (.getRawUserInfo uri))
           (nil? (.getRawQuery uri))
           (nil? (.getRawFragment uri))))
    (catch URISyntaxException _
      false)))

(def cli-options
  [["-s" "--server URL" "Translation server URL"
    :default default-server]
   ["-m" "--model MODEL" "Optional model identifier"]
   ["-h" "--help" "Show usage information"]])

(defn- endpoint [^String server-url]
  (loop [end (.length server-url)]
    (if (and (pos? end) (= \/ (.charAt server-url (dec end))))
      (recur (dec end))
      (str (subs server-url 0 end) "/v1/chat/completions"))))

(defn- request-options [text model]
  {:as :reader
   :content-type :json
   :headers {"Accept" "text/event-stream"}
   :throw-exceptions false
   :save-request true
   :body (json/write-str
          (cond-> {:stop ["<|plamo:op|>"]
                   :stream true
                   :messages [{:role "system"
                               :content "Input English, translate into Japanese using ですます-style."}
                              {:role "user"
                               :content text}]}
            model (assoc :model model)))})

(defn- event-data [line]
  (when (str/starts-with? line "data:")
    (str/trim (subs line 5))))

(defn- write-event! [payload]
  (let [event (try
                (json/read-str payload :extra-data-fn json/on-extra-throw)
                (catch Exception e
                  (throw (ex-info "Invalid JSON in the translation stream." {} e))))
        content (get-in event ["choices" 0 "delta" "content"])]
    (when-not (map? event)
      (throw (ex-info "Invalid event in the translation stream." {})))
    (when (get event "error")
      (throw (ex-info "The server reported an error in the translation stream." {})))
    (when (and (contains? event "choices") (not (vector? (get event "choices"))))
      (throw (ex-info "Invalid choices in the translation stream." {})))
    (when (some? content)
      (when-not (string? content)
        (throw (ex-info "Invalid content in the translation stream." {})))
      (print content)
      (flush))))

(defn- write-translation! [reader]
  ;; Chat completions send one JSON object per data line. Accept a final EOF as
  ;; well as [DONE], since some compatible servers omit the sentinel.
  (loop [lines (seq (line-seq reader))
         seen-event? false]
    (if-let [line (first lines)]
      (let [payload (event-data line)]
        (cond
          (= "[DONE]" payload) nil
          (str/blank? payload) (recur (next lines) seen-event?)
          :else (do
                  (write-event! payload)
                  (recur (next lines) true))))
      (when-not seen-event?
        (throw (ex-info "The server returned no translation events." {}))))))

(defn- close-response! [{:keys [request body]}]
  ;; Closing a chunked body reads it to the end. Abort the request first so that
  ;; a server that keeps the response open cannot block the CLI.
  (some-> ^HttpUriRequest (:http-req request) .abort)
  (when body
    (try
      (.close ^Closeable body)
      (catch IOException _))))

(defn- translate! [server-url model text]
  (let [{:keys [status body] :as response}
        (try
          (http/post (endpoint server-url) (request-options text model))
          (catch Exception e
            (throw (ex-info "Could not reach the translation server." {} e))))]
    (try
      (when-not (= 200 status)
        (throw (ex-info (str "Translation server returned HTTP " status ".") {})))
      (when-not body
        (throw (ex-info "The server returned no translation events." {})))
      (write-translation! body)
      (finally
        (close-response! response)))))

(defn- print-errors! [errors]
  (binding [*out* *err*]
    (doseq [message errors]
      (println message)))
  1)

(defn- run-cli [args]
  (let [{:keys [options arguments errors summary]} (parse-opts args cli-options :no-defaults true)
        server-url (or (:server options) (first arguments) default-server)
        model (:model options)]
    (cond
      (:help options)
      (do (println "Usage: plamo-2-translator [options] [SERVER_URL]")
          (println summary)
          0)

      errors
      (print-errors! errors)

      (or (> (count arguments) 1)
          (and (:server options) (seq arguments)))
      (print-errors! ["Specify at most one server URL, either positionally or with --server."])

      (not (server-url? server-url))
      (print-errors! ["Server URL must be an HTTP(S) URL without credentials, query, or fragment."])

      (and (some? model) (str/blank? model))
      (print-errors! ["Model identifier must not be blank."])

      :else
      (try
        (let [input (slurp *in*)]
          (when-not (str/blank? input)
            (translate! server-url model input)))
        0
        (catch clojure.lang.ExceptionInfo e
          (print-errors! [(.getMessage e)]))
        (catch IOException _
          (print-errors! ["Could not read the translation input or response."]))))))

(defn -main [& args]
  (let [status (run-cli args)]
    (when-not (zero? status)
      (System/exit status))))
