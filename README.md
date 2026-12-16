<p align="center"><img src="docs/assets/banner.png" alt="plamo-2-translator: Translate English text to polite Japanese with a PLaMo-2 server" width="880"></p>

<p align="center"><strong>Translate English text to polite Japanese with a PLaMo-2 server</strong></p>

<p align="center"><a href="LICENSE"><img src="https://img.shields.io/github/license/conao3/clojure-plamo-2-translator" alt="License"></a> <a href="https://github.com/conao3/clojure-plamo-2-translator/stargazers"><img src="https://img.shields.io/github/stars/conao3/clojure-plamo-2-translator?style=flat" alt="GitHub stars"></a></p>

<p align="center"><a href="#installation">Installation</a> | <a href="#usage">Usage</a> | <a href="#license">License</a></p>

<h1>plamo-2-translator</h1>

A lightweight Clojure CLI tool for English to Japanese translation powered by PLaMo-2.

## Overview

This tool reads English text from stdin and outputs Japanese translation to stdout using streaming. It connects to a local PLaMo-2 server and produces natural Japanese in polite form (desu/masu style).

## Requirements

- Java 11+
- Clojure CLI tools
- A running PLaMo-2 compatible server

## Installation

Clone the repository and build the standalone JAR:

```bash
git clone https://github.com/conao3/clojure-plamo-2-translator.git
cd clojure-plamo-2-translator
clojure -T:build uber
```

## Usage

Pipe English text into the CLI. The default server is `http://localhost:8080`:

```bash
printf '%s\n' 'Hello, world!' | java -jar target/plamo-2-translator-standalone.jar
```

Pass a server as a positional URL or use `-s` / `--server`. If your server
requires a model identifier, pass `-m` / `--model`:

```bash
clojure -M -m plamo-2-translator.plamo-2-translator \
  --server http://localhost:8080 --model YOUR_MODEL < input.txt > translation.txt
```

Use `--help` for all options. A server URL is a base URL: the CLI appends
`/v1/chat/completions`. The model is omitted from the request unless specified,
so servers that pick their own default still work.

## How It Works

The CLI reads the complete input from stdin and sends it in one request to the
server's OpenAI-compatible streaming chat-completions endpoint. Provide a
server you trust: it receives the full input. Empty or whitespace-only input
makes no request.

Only translation text is written to stdout, with no added newline. HTTP,
connection, and response errors are reported on stderr with a nonzero exit
status. If a stream fails after yielding text, stdout may already contain a
partial translation.

## Development

```bash
# Run tests against mocked HTTP responses; no translation server needed
clojure -M:test

# Build the library JAR and standalone uberjar
clojure -T:build jar
clojure -T:build uber
```

## License

Apache-2.0
