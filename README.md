<p align="center"><img src="docs/assets/banner.png" alt="plamo-2-translator: Translate English text to polite Japanese with a PLaMo-2 server" width="880"></p>
<p align="center"><strong>Translate English text to polite Japanese with a PLaMo-2 server</strong></p>
<p align="center"><a href="LICENSE"><img src="https://img.shields.io/github/license/conao3/clojure-plamo-2-translator" alt="License"></a> <a href="https://github.com/conao3/clojure-plamo-2-translator/stargazers"><img src="https://img.shields.io/github/stars/conao3/clojure-plamo-2-translator?style=flat" alt="GitHub stars"></a></p>
<p align="center"><a href="#quick-start">Quick Start</a> | <a href="#usage">Usage</a> | <a href="#build-and-test">Build and Test</a> | <a href="#license">License</a></p>

Translating English snippets into polite Japanese from a terminal pipeline with a local PLaMo-2 model normally requires hand-crafted HTTP requests and streaming response parsing. `plamo-2-translator` reads English from standard input and streams polite Japanese translations from any OpenAI-compatible PLaMo-2 server.

## Quick Start

Start an OpenAI-compatible PLaMo-2 server (default endpoint: `http://localhost:8080`), clone the repository, and pipe English text into the CLI:

```bash
git clone https://github.com/conao3/clojure-plamo-2-translator.git
cd clojure-plamo-2-translator
echo "Hello, how are you today?" | clojure -M -m plamo-2-translator.plamo-2-translator
```

Tokens stream directly to standard output:

```text
こんにちは、本日の調子はいかがですか？
```

## Usage

```bash
clojure -M -m plamo-2-translator.plamo-2-translator [options] < input.txt
```

| Option | Description | Default |
| --- | --- | --- |
| `-s`, `--server URL` | OpenAI-compatible PLaMo-2 server URL | `http://localhost:8080` |
| `-m`, `--model NAME` | Model identifier sent to the server | Server default |
| `--help` | Print usage summary and exit | |

Example targeting a custom server and model:

```bash
echo "Please review this pull request." | \
  clojure -M -m plamo-2-translator.plamo-2-translator \
    --server http://127.0.0.1:8080 \
    --model plamo-2-translate
```

## Build and Test

- **Build standalone uberjar**: `clojure -T:build uber` (writes `target/plamo-2-translator-standalone.jar`)
- **Run uberjar**: `echo "Thank you." | java -jar target/plamo-2-translator-standalone.jar`
- **Run tests**: `clojure -M:test`

## License

Copyright conao3. Licensed under the [Apache License 2.0](LICENSE).
