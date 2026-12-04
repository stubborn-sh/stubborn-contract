# Messaging Contracts

Messaging contracts define the interaction between a message **producer** (the service sending events) and a **consumer** (the service processing them). Stubborn Contract supports:

- **Input-triggered** contracts — a consumer sends a message, the producer responds
- **Output-only** contracts — the producer publishes a message without input

Supported brokers: Kafka, Spring Cloud Stream, AMQP (ActiveMQ Artemis), JMS, Spring Integration.

## Input-triggered contract

The consumer sends a message on the input channel/topic and expects a response on the output channel:

```yaml
label: triggerOrder
input:
  triggeredBy: triggerOrder()
outputMessage:
  sentTo: orders-out
  body:
    orderId: 123
    status: CREATED
  headers:
    contentType: application/json
  matchers:
    body:
      - path: $.orderId
        type: by_type
```

The `triggeredBy` value is the name of a method the generated test will call on the producer's test base class to trigger the message flow.

## Output-only contract

The producer publishes spontaneously (scheduled jobs, domain events, etc.):

```yaml
outputMessage:
  sentTo: payment-events
  body:
    eventType: PAYMENT_COMPLETED
    amount: 99.99
    currency: USD
  headers:
    contentType: application/json
```

## The `input` block

A messaging contract is **trigger → output**: the `input` block names the trigger, and
`outputMessage` describes what the producer publishes as a result. `input` supports two fields
(see the [schema](./yaml-contracts#input-object)):

```yaml
label: processPayment
input:
  triggeredBy: sendPayment()   # a method on the test base class that makes the app publish
outputMessage:
  sentTo: payments-out
  body:
    eventType: PAYMENT_COMPLETED
    amount: 99.99
  headers:
    contentType: application/json
```

`triggeredBy` calls a method on the base class to provoke the producer; `assertThat` optionally
calls a method afterwards. A consumer that merely *reads* a message is verified by running its own
test against the stub-triggered message (see the stub-runner messaging guides), not by a separate
input-message contract.

## Body and header matchers

The same matcher types available for HTTP contracts work for messaging:

```yaml
outputMessage:
  body:
    orderId: 123
    createdAt: "2024-01-15T10:00:00Z"
  matchers:
    body:
      - path: $.orderId
        type: by_type
      - path: $.createdAt
        type: by_timestamp
  headers:
    contentType: application/json
```

## Kafka-specific setup

For Kafka contracts, add the Kafka messaging verifier to your producer test:

```xml
<dependency>
  <groupId>sh.stubborn</groupId>
  <artifactId>stubborn-contract-starter-verifier</artifactId>
  <scope>test</scope>
</dependency>
```

In `application.yml` (test):

```yaml
spring:
  kafka:
    bootstrap-servers: ${spring.embedded.kafka.brokers}
```

The base class for generated tests must implement `ContractVerifierMessage` / extend `MessagingBase`:

```java
@SpringBootTest
@AutoConfigureMessageVerifier
public abstract class MessagingBase {
    @Autowired
    private OrderService orderService;

    public void triggerOrder() {
        orderService.createOrder(new CreateOrderRequest(123L, "STANDARD"));
    }
}
```

### Record keys and tombstones (compacted topics)

On a compacted topic the record key is the identity of a record, and a tombstone (a
record with a key and a `null` value) deletes it. Kafka-specific details like these live
in the contract's `metadata.kafka.outputMessage` section, so the contract itself stays
transport-neutral. A record under a key:

<<< @/examples/contract-kafka-record.yml

A tombstone for that key (no `body`):

<<< @/examples/contract-kafka-tombstone.yml

When the producer generates the key (a UUID, a sequence number), match it with a
`keyMatcher` instead of fixing it, and keep `key` as the concrete key the stub publishes:

<<< @/examples/contract-kafka-key-matcher.yml

Because a contract selects its record, one trigger that publishes several records is
covered by several contracts with the same `triggeredBy`. Renaming a SKU, for example,
publishes a tombstone for the old SKU and a record for the new one: one contract with the
old key and `tombstone: true`, one with the new key and the new body. Without a key, a key
matcher or a tombstone, the first record on the topic is checked.

The receiver exposes the key as the `kafka_receivedMessageKey` header (the name Spring
Kafka uses). Keys are plain UTF-8 strings. The topic is read from the beginning, so a
record left on it by an earlier test can still match a key: use a fresh broker per test run
(Testcontainers) or keys that are unique to a test.

This is supported by the Spring-free Kafka building block
(`stubborn-contract-messaging-kafka`), which `@AutoConfigureMessageVerifier` and the stub
runner use for Kafka. All `kafka` metadata entries:

<!--@include: ./_generated/metadata-kafka.md-->

### Avro payloads

To send an output message Avro-serialized, give the contract a schema under
`metadata.kafka.avro`. Use `schema` for a `classpath:` location, a filesystem path or inline
schema JSON:

```yaml
metadata:
  kafka:
    avro:
      schema: classpath:avro/Book.avsc
```

Or use `schemaFromFile` to keep the `.avsc` next to the contract. Like `bodyFromFile`, the path
is relative to the contract file. Its contents are read when the contract is parsed and inlined
as `schema`, so the generated producer tests and the stub runner both get the schema without
the file being on their classpath:

```yaml
metadata:
  kafka:
    avro:
      schemaFromFile: Book.avsc
```

Set either `schema` or `schemaFromFile`, not both; a contract with both fails to parse, and so
does one whose `schemaFromFile` points to a missing file.

#### How a triggered stub sends an Avro message

The stub runner builds the Avro record of the schema from the contract body and publishes it
with the record key, so a consumer with a schema-registry Avro deserializer (a
`@KafkaListener`, a Kafka Streams topology, a view synchronizer) reads it the way it reads the
provider's records:

- The Kafka sender (`stubborn-contract-messaging-kafka`) serializes the record with the
  `KafkaAvroSerializer` of `io.confluent:kafka-avro-serializer`, configured from the
  application's producer properties. Set `spring.kafka.properties.schema.registry.url` (a
  `mock://` URL works in tests) and put `kafka-avro-serializer` on the test classpath. The
  serializer registers the contract's schema and writes with it, as the provider does. To
  serialize another way, give `StubbornKafkaMessageVerifierSender` your own Avro value
  serializer.
- The record key is `metadata.kafka.outputMessage.key`, or else the `kafka_messageKey`
  header of the output message (the Spring Kafka convention). The other headers are sent as
  record headers.

The schema, not the look of a value, decides its type:

| Avro type | Contract body value |
|---|---|
| `string`, `["null", "string"]` | Any YAML string, sent as it is, even when it looks like JSON (`"{}"`, `'{"a":1}'`) |
| `bytes`, `fixed` | **Base64 text**, since YAML cannot hold raw bytes (`content: aGVsbG8=`). A `byte[]` body built in code is sent as it is |
| `bytes` / `fixed` with the `decimal` logical type | A number (`amount: 12.50`) |
| `int` with `date`, `long` with `timestamp-millis` / `timestamp-micros` | An ISO date or timestamp (`2026-01-02`, `2026-01-02T03:04:05Z`) or the number |
| `enum` | The symbol |
| A field missing from the body | Its schema default, or `null` when it is nullable |

A body from `bodyFromFileAsBytes` is taken as an already encoded record and sent byte for byte.

## Spring Cloud Stream

With Spring Cloud Stream, the `sentTo` value maps to a **binding name** (not a topic name):

```yaml
outputMessage:
  sentTo: orders-out-0    # binding name, not Kafka topic
```

## RabbitMQ (AMQP)

Add `spring-boot-starter-amqp` and the Spring-free RabbitMQ building block
`stubborn-contract-messaging-rabbit`; `@AutoConfigureMessageVerifier` then wires the
`StubbornRabbitMessageVerifierSender` / `…Receiver` against your Spring AMQP connection
factory. The `sentTo` value is the queue name.

## JMS (ActiveMQ Artemis)

Add `spring-boot-starter-artemis` and the Spring-free JMS building block
`stubborn-contract-messaging-jms`. The `sentTo` value is the queue/topic name.

## Stub Runner for messaging consumers

When a consumer test needs to receive messages from a stub:

```java
@AutoConfigureStubRunner(ids = "sh.stubborn:order-service:+:stubs:8080")
@SpringBootTest
class OrderConsumerTest {
    @Autowired
    private StubTrigger stubTrigger;

    @Test
    void should_process_created_order() {
        stubTrigger.trigger("triggerOrder");
        // assert consumer side effects
    }
}
```

When the trigger publishes to a **real broker** (Testcontainers or an embedded broker),
put the matching Spring-free building block on the test classpath so the correct
raw-bytes sender is wired — `stubborn-contract-messaging-kafka` for Kafka,
`stubborn-contract-messaging-rabbit` for RabbitMQ, `stubborn-contract-messaging-jms`
for JMS — alongside your broker starter (`spring-boot-starter-kafka` /
`-amqp` / `-artemis`). The `kafka-consumer` and `rabbit-consumer` samples show the full
setup.

### Zero-config JSON conversion for typed listeners

A triggered messaging stub is published to a **real broker** as raw JSON bytes with a
`contentType=application/json` header and **no** `__TypeId__` header. When the consumer's
listener binds a **typed** parameter — for example:

```java
@KafkaListener(topics = "orders")
void onOrder(Order order) { ... }        // Kafka

@RabbitListener(queues = "orders")
void onOrder(Order order) { ... }        // RabbitMQ

@JmsListener(destination = "orders")
void onOrder(Order order) { ... }        // JMS (ActiveMQ Artemis)
```

Stubborn registers a JSON message converter out of the box (through
`@AutoConfigureMessageVerifier`, which `@AutoConfigureStubRunner` includes) so the JSON body is
deserialized into the type inferred from the listener method parameter. You do **not** have to
hand-configure a `JsonDeserializer`, a `RecordMessageConverter`, a `MessageConverter`, or a
`JmsListenerConfigurer` — this restores the zero-config experience Spring Cloud Contract users
had with its in-memory binder.

The converter is added only when the consumer has not already defined one **and** has not
configured its own `spring.kafka.consumer.value-deserializer` (a consumer that sets, say, a
`JsonDeserializer` already yields a typed value, so Stubborn backs off rather than
double-converting). Either way, a project that configures its own conversion keeps full
control. To opt out entirely, set:

```properties
stubborn.contract.messaging.consumer-converters.enabled=false
```

## Messaging backends

The Spring-free messaging abstractions (`MessageVerifierSender` / `MessageVerifierReceiver`,
`ContractMessage`) live in the core `stubborn-contract-verifier` module. The concrete Spring
backends that implement them are auto-configured by `@AutoConfigureMessageVerifier` in
`stubborn-contract-verifier-spring-boot`:

| Backend | Where |
|---------|-------|
| Spring Integration | `stubborn-contract-verifier-spring-boot` (`integration`) |
| JMS | `stubborn-contract-verifier-spring-boot` (`jms`) |
| Apache Camel | `stubborn-contract-verifier-spring-boot` (`camel`) |
| Apache Avro payloads | `stubborn-contract-verifier-spring-boot` (`avro`) |
| Spring Cloud Stream | `stubborn-contract-verifier-spring-cloud` |
| Kafka | `stubborn-contract-messaging-kafka` |
| RabbitMQ | `stubborn-contract-messaging-rabbit` |

`@AutoConfigureMessageVerifier` picks the backend present on the classpath, so in most projects
you add the relevant Spring Boot messaging starter and Stubborn wires the rest. See
[Modules & Architecture](./modules) for how these sit in the tier model.

## Spring-free building blocks (Kafka, RabbitMQ, JMS)

Underneath the Spring auto-configuration, each broker has a **Spring-free building block** — a
`MessageVerifierSender` and a `MessageVerifierReceiver` built directly on the broker client
(no `KafkaTemplate` / `RabbitTemplate` / `JmsTemplate`). They carry no Spring dependency, so
the same verifier drives contract verification from **any** JVM runtime — plain JUnit, Quarkus,
Micronaut, Helidon — and the Spring integration simply builds on top of them.

| Transport | Module | Sender / Receiver |
|-----------|--------|-------------------|
| Kafka | `stubborn-contract-messaging-kafka` | `StubbornKafkaMessageVerifierSender` / `…Receiver` |
| RabbitMQ | `stubborn-contract-messaging-rabbit` | `StubbornRabbitMessageVerifierSender` / `…Receiver` |
| JMS | `stubborn-contract-messaging-jms` | `StubbornJmsMessageVerifierSender` / `…Receiver` |

The sender and receiver are **independent types** (not one class implementing both), so a project
can override just the send side or just the receive side.

```java
var sender = new StubbornKafkaMessageVerifierSender(bootstrapServers);
var receiver = new StubbornKafkaMessageVerifierReceiver(bootstrapServers);

sender.send("{\"id\":42}", Map.of("contentType", "application/json"), "orders", null);
KafkaMessage message = receiver.receive("orders", 15, TimeUnit.SECONDS, null);
```

The last argument is the contract. With `null` the Kafka sender publishes without a key and
the receiver returns the first record; pass the contract to apply its `kafka.outputMessage`
metadata (see [Record keys and tombstones](#record-keys-and-tombstones-compacted-topics)).

### Text and binary payloads

A contract payload is either **text** or **binary**, and the building blocks round-trip both
faithfully:

- A **`String`** payload (JSON, XML, plain text — the common contract body compared as text) is
  sent as text and received back as a `String`. When a contract specifies no `contentType`, the
  building blocks default it to `application/json`.
- A **`byte[]`** payload (an Avro or Protobuf body compared byte-for-byte) is sent verbatim and
  received back as a `byte[]`, with **no UTF-8 round-trip** to corrupt it. When a contract
  specifies no `contentType`, the building blocks default it to `application/octet-stream`.

The `contentType` header carries the text/binary distinction across the broker, so
`send(bytes)` reconstructs to `byte[]` and `send(text)` to `String`. On the wire each transport
uses its native binary carrier — Kafka a byte-array value serializer, RabbitMQ the raw AMQP body,
JMS a `BytesMessage` (versus a `TextMessage` for text). The single source of truth for this
convention is `MessagePayloads` in `stubborn-contract-verifier`.

```java
byte[] avro = encodeAvro(order);
sender.send(avro, Map.of(), "orders-avro", null);        // sent as application/octet-stream
KafkaMessage message = receiver.receive("orders-avro", 15, TimeUnit.SECONDS, null);
assert message.getPayload() instanceof byte[];           // preserved verbatim
```

### Cross-transport parity (conformance TCK)

`stubborn-contract-messaging-tck` holds a single transport-neutral conformance suite,
`AbstractMessageVerifierConformanceTests`, that Kafka, RabbitMQ and JMS each run against a **real
broker** (Testcontainers, or an embedded in-VM broker for JMS). It locks the same behaviour for
every transport — payload and header preservation for **both** a text (JSON) payload and a
binary (`byte[]`) payload — so the three building blocks stay interchangeable at the
contract-verification level.

## See also

- [HTTP Contracts](./http-contracts)
- [Stub Runner Reference](./stub-runner)
- [Spring Boot Auto-configuration](./stub-runner-spring-boot)
- [Modules & Architecture](./modules)
