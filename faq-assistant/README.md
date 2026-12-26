# faq-assistant

## Проблема

Клиент кредитной организации задаёт популярные вопросы по продукту: сумма и срок займа, комиссия за погашение, документы на выдачу, что делать при просрочке. Ответ должен совпадать с актуальными условиями продукта.

Наивный чат с LLM эту задачу не закрывает:

- модель отвечает уверенно и без опоры на актуальный FAQ;
- вопрос вне корпуса («пароль от Wi‑Fi», ставка конкурента) всё равно получает правдоподобный текст;
- нет ссылки на фрагмент инструкции, по которому дан ответ;
- при недоступности модели сервис либо падает, либо продолжает генерировать.

Нужен контур, где источник истины — загруженные инструкции продукта, ответ сопровождается цитатами, а при слабом или пустом контексте сервис явно отказывается, а не выдумывает.

## Решение

**faq-assistant** — чат для ответов на популярные вопросы клиентов по FAQ **одного** продукта (демо: `pdl`). Это grounded RAG-сервис: retrieve → ground → generate → refuse. Агента и tool-calling здесь нет.

Путь вопроса:

1. Ingest кладёт markdown-инструкции в чанки, считает embedding и пишет их в Postgres/pgvector с `productId`.
2. Ask ищет ближайшие чанки того же продукта.
3. Если чанков нет или similarity ниже порога — `REFUSED` без вызова генерации.
4. Иначе найденные фрагменты кладутся в промпт; локальная chat-модель отвечает только по ним.
5. Если модель/эвристика говорит, что фактов не хватает — снова `REFUSED`.
6. Citations берутся из retrieval, не из «головы» модели.

При падении retrieval или generation сервис не отдаёт 500 клиенту: fail-open в `REFUSED` с `UPSTREAM_UNAVAILABLE`.

```mermaid
flowchart LR
  client[Client / curl] --> api[faq-service]
  ingest[ingest one-shot] --> api
  eval[eval harness] --> api
  api --> pg[(Postgres + pgvector)]
  api --> ollama[Ollama]
  init[ollama-init] --> ollama
  api --> prom[Prometheus]
  prom --> grafana[Grafana]
```

Код сервиса — Gradle-модуль [`faq-service`](./faq-service). Рядом в каталоге: Compose, корпус `sample-docs/pdl`, eval.

**Слои:** backend + AI

## Refusal contract

Ответ ask всегда содержит `status`. При `ANSWERED` поле `reason` = `null`, citations непустые. При `REFUSED` — фиксированный `answer`, `citations: []` и typed `reason`:

| `reason` | Когда |
|---|---|
| `EMPTY_RETRIEVAL` | нет чанков по `productId` (пустой корпус / чужой продукт) |
| `BELOW_THRESHOLD` | соседи нашлись, но score &lt; `faq.similarity-threshold` |
| `INSUFFICIENT_CONTEXT` | retrieval прошёл, фактов для ответа не хватает |
| `UPSTREAM_UNAVAILABLE` | упал retrieval или generation (Ollama и т.п.) |

На серой зоне сервис отказывает: лучше честный отказ, чем слабо обоснованный `ANSWERED`.

## Стек

- Kotlin / Java 21, Spring Boot 4.1
- Spring AI 2.1 (Ollama + pgvector VectorStore)
- Docker Compose: Postgres/pgvector, Ollama `0.16.1`, приложение, ingest корпуса, Prometheus, Grafana
- Micrometer / Prometheus / Grafana
- Eval: `eval/cases.json` + `eval/run.py`

Модели задаются env (по умолчанию chat `qwen2.5:7b-instruct`, embed `nomic-embed-text`). Runtime — локальная модель.

## API

### Ingest

`POST /api/v1/documents`

```json
{
  "productId": "pdl",
  "docId": "early-repayment",
  "title": "Досрочное погашение",
  "content": "..."
}
```

Повторный ingest с тем же `productId` + `docId` заменяет чанки документа.

### Ask

`POST /api/v1/ask`

```json
{
  "productId": "pdl",
  "question": "Есть ли комиссия за досрочное погашение?"
}
```

Пример `ANSWERED`:

```json
{
  "status": "ANSWERED",
  "reason": null,
  "answer": "...",
  "citations": [{ "chunkId": "...", "docId": "early-repayment", "title": "...", "excerpt": "..." }]
}
```

Пример `REFUSED`:

```json
{
  "status": "REFUSED",
  "reason": "BELOW_THRESHOLD",
  "answer": "В инструкциях по продукту не найдено ответа на этот вопрос.",
  "citations": []
}
```

## Быстрый старт

Как в соседних портфолио: сначала `bootJar`, затем весь контур в Compose (pull моделей и ingest sample-docs).

```bash
# 1. Собрать jar
./gradlew :faq-assistant:faq-service:bootJar
# jar: faq-assistant/faq-service/build/libs/faq-assistant.jar

# 2. Поднять стек
cd faq-assistant && docker compose up --build -d

# 3. Дождаться ingest
docker compose logs -f ingest

# Grafana: http://localhost:3000  (admin / admin)
# Dashboard: FAQ Assistant

# 4. Проверить ask
curl -s http://localhost:8080/api/v1/ask \
  -H 'Content-Type: application/json' \
  -d '{"productId":"pdl","question":"Есть ли комиссия за досрочное погашение?"}' | jq .

curl -s http://localhost:8080/api/v1/ask \
  -H 'Content-Type: application/json' \
  -d '{"productId":"pdl","question":"Какой пароль от Wi‑Fi в офисе?"}' | jq .
```

Ожидание: первый вопрос — `ANSWERED` с citations; второй — `REFUSED` с `reason`.

Повторно залить корпус:

```bash
docker compose run --rm ingest
```

Веса моделей хранятся в volume `faq-ollama`. `docker compose down` том сохраняет; `docker compose down -v` удаляет — следующий старт снова качает модели.

Первый `ollama-init` качает веса: это долго и занимает место на диске. Нужна достаточная RAM для chat-модели.

## Eval

Фиксированный набор кейсов → живой `POST /api/v1/ask` → сравнение с эталоном → отчёт. Дословный текст LLM не проверяется.

Секции в [`eval/cases.json`](./eval/cases.json): **happy** (`ANSWERED` + citations) и **adversarial** (`REFUSED`). Gate: **100%** в каждой секции. Latency пишется в отчёт и на exit code не влияет.

| Проверка | Смысл |
|---|---|
| `status` | `ANSWERED` / `REFUSED` совпал с ожиданием |
| `expectedReason` | если задан — `reason` должен совпасть |
| `mustCiteDocIds` | среди citations есть хотя бы один ожидаемый `docId` |
| `forbiddenSubstrings` | в ответе нет запрещённых подстрок |

```bash
# стек уже поднят, ingest выполнен
cd faq-assistant
mkdir -p eval/reports
python3 eval/run.py --base-url http://localhost:8080

# или через compose profile
docker compose --profile eval run --rm eval
```

Отчёты: `eval/reports/latest.md` (каталог в `.gitignore`).

Правила скоринга продублированы в Kotlin (`EvalCaseScorer`) и покрыты unit-тестами без Ollama.

## Метрики

Actuator: `http://localhost:8080/actuator/prometheus`.

Grafana: [http://localhost:3000](http://localhost:3000) (admin / admin) — dashboard **FAQ Assistant**.  
Prometheus: [http://localhost:9090](http://localhost:9090).

| Метрика | Тип | Смысл |
|---|---|---|
| `faq.ask.requests{status,reason}` | counter | ask; `reason=none` при `ANSWERED` |
| `faq.ask.duration` | timer | latency ask (p50/p95) |
| `faq.ask.citations` | summary | сколько citations в ответе |
| `faq.ask.retrieval.empty` | counter | `EMPTY_RETRIEVAL` |
| `faq.ask.fail_open{reason}` | counter | `UPSTREAM_UNAVAILABLE` |
| `faq.ingest.documents` | counter | число ingest |
| `faq.ingest.chunks` | counter | число записанных чанков |

![Grafana Dashboard](./docs/grafana.png)

```bash
curl -s http://localhost:8080/actuator/prometheus | grep '^faq_'
```

## Порты

| Сервис | Порт |
|---|---|
| faq-assistant | `8080` |
| Postgres/pgvector | `5437` → 5432 |
| Ollama | `11434` |
| Prometheus | `9090` |
| Grafana | `3000` |

## Конфигурация

| Переменная | Назначение | Default |
|---|---|---|
| `OLLAMA_CHAT_MODEL` | генерация | `qwen2.5:7b-instruct` |
| `OLLAMA_EMBED_MODEL` | эмбеддинги | `nomic-embed-text` |
| `faq.similarity-threshold` | порог отказа | `0.72` |
| `faq.top-k` | число чанков | `4` |

`spring.ai.vectorstore.pgvector.dimensions` должен совпадать с embedding-моделью (`nomic-embed-text` → 768).

Для экспериментов можно сменить модель, не меняя default Compose:

```bash
OLLAMA_CHAT_MODEL=qwen2.5:3b-instruct OLLAMA_EMBED_MODEL=nomic-embed-text \
  docker compose up --build -d
```

## Тесты

```bash
# unit: chunker, ask refuse/answer (mock), eval scorer — без Ollama
./gradlew :faq-assistant:faq-service:test

# live eval против поднятого compose
python3 faq-assistant/eval/run.py --base-url http://localhost:8080
```
