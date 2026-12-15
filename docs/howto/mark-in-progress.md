# How Can I Mark that a Contract Is in Progress?

If a contract is in progress, it means that, on the producer side, the generated test is disabled, but the stub is generated. You can read more about this in the [Contract DSL section](../reference/contract-dsl#ignoring-contracts).

## Marking a Contract as In Progress

In the Groovy DSL, you can mark a contract as in progress as follows:

```groovy
Contract.make {
    inProgress()
    request {
        method PUT()
        url '/api/test'
        // ...
    }
    response {
        status 200
        // ...
    }
}
```

In YAML:

```yaml
inProgress: true
request:
  method: PUT
  url: /api/test
response:
  status: 200
```

## Behavior

When a contract is marked as `inProgress`:

- **On the producer side**: The test generated for this contract is disabled. This means you don't have to implement the feature yet.
- **On the consumer side**: A stub IS generated. This means the consumer can start developing against the stub before the producer has implemented the feature.

## CI Build Considerations

In a CI build, before going to production, you would like to ensure that no in-progress contracts are on the classpath, because they may lead to false positives. For this reason, by default, in the Stubborn Contract plugin, we set the value of `failOnInProgress` to `true`.

If you want to allow such contracts when tests are to be generated, set the flag to `false` in your Maven plugin configuration:

```xml
<plugin>
    <groupId>sh.stubborn</groupId>
    <artifactId>stubborn-contract-maven-plugin</artifactId>
    <configuration>
        <failOnInProgress>false</failOnInProgress>
    </configuration>
</plugin>
```

Or in your Gradle build:

```groovy
contracts {
    failOnInProgress = false
}
```

## Running In-Progress Tests Without Failing the Build

To see how far the producer is from meeting an in-progress contract, set `runInProgressTests` to `true`. The generated tests then run instead of being disabled. A test whose contract is not met yet is reported as aborted (skipped), with the original failure as its cause, so it does not fail the build. A test whose contract is already met passes. That tells you the `inProgress` marker can be removed.

Combine it with `failOnInProgress` set to `false`; otherwise generation stops as soon as an in-progress contract is found:

```xml
<plugin>
    <groupId>sh.stubborn</groupId>
    <artifactId>stubborn-contract-maven-plugin</artifactId>
    <configuration>
        <failOnInProgress>false</failOnInProgress>
        <runInProgressTests>true</runInProgressTests>
    </configuration>
</plugin>
```

```groovy
contracts {
    failOnInProgress = false
    runInProgressTests = true
}
```

From the Maven command line, pass `-DfailOnInProgress=false -DrunInProgressTests=true`.

The Maven plugin regenerates tests only when contract files are added or removed, so run `mvn clean` after changing `runInProgressTests`. Gradle picks up the change on its own.

Contracts that are also marked as ignored stay disabled. `runInProgressTests` is supported for the JUnit 5, TestNG and Spock test frameworks. A `CUSTOM` test framework fails generation with an explicit error.

The generated test is marked with the `InProgress` annotation of its test framework, and the test body is left as it is:

| Test framework | Annotation | How a failure is turned into a skip |
|---|---|---|
| JUnit 5 | `sh.stubborn.contract.verifier.inprogress.junit.InProgress` | A JUnit extension aborts the test, also when its `@BeforeEach` or `@AfterEach` fails |
| TestNG | `sh.stubborn.contract.verifier.inprogress.testng.InProgress` | The `InProgressListener`, registered with `@Listeners` on the generated class, marks the test as skipped |
| Spock | `sh.stubborn.contract.verifier.inprogress.spock.InProgress` | A Spock extension aborts the feature, also when a `then:` condition fails or its `setup()` or `cleanup()` fails |

The annotations live in `stubborn-contract-verifier`, which the generated tests already depend on.
