# `dao.star` Standalone Quick Start

Build and run a standalone `dao.star` Mode 1 web application on **JVM** (uberjar) or **Jolt** (single native binary). Both embed Datastar directly in the `/` HTML response and require no external web server or asset directory.

## 1. JVM Uberjar

**Build:**
```sh
bin/build-daostar-jvm target/dao-star-standalone.jar
```
*(Omit the argument to default to `target/dao-star-standalone.jar`.)*

**Run** (from any directory):
```sh
java -jar target/dao-star-standalone.jar --port 8080
# optional: --host 0.0.0.0 --port 8080
```

## 2. Jolt Native Binary

**Build:**
```sh
bin/build-daostar-jolt target/daostar-standalone
```

**Run** (from any directory, zero external runtime dependencies):
```sh
target/daostar-standalone --port 8080
# optional: --host 0.0.0.0 --port 8080
```

## Endpoints

Once running, open `http://127.0.0.1:8080/` in a browser:
- `GET /` — serves the HTML document with embedded Datastar.
- `GET /s/<token>` — opens the SSE subscription stream.
- `POST /k/<token>` — dispatches user actions to the `yin.vm` session and pushes DOM patches over SSE.
- Other HTTP methods (e.g., `HEAD`, `OPTIONS`) return `501`.
