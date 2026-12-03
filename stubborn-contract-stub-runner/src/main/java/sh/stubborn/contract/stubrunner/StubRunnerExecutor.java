/*
 * Copyright 2013-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package sh.stubborn.contract.stubrunner;

import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.internal.DslProperty;
import sh.stubborn.contract.spec.internal.FromFileProperty;
import sh.stubborn.contract.spec.internal.Headers;
import sh.stubborn.contract.spec.internal.OutputMessage;
import sh.stubborn.contract.stubrunner.AvailablePortScanner.PortCallback;
import sh.stubborn.contract.stubrunner.provider.wiremock.WireMockHttpServerStub;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.converter.YamlContractConverter;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;
import sh.stubborn.contract.verifier.messaging.internal.ContractVerifierMessageMetadata;
import sh.stubborn.contract.verifier.messaging.noop.NoOpStubMessages;
import sh.stubborn.contract.verifier.util.BodyExtractor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs stubs for a particular {@link StubServer}.
 *
 * @author Marcin Grzejszczak
 * @since 1.0.0
 */
class StubRunnerExecutor implements StubFinder {

	static final Set<StubServer> STUB_SERVERS = Collections.synchronizedSet(new HashSet<>());

	private static final Log log = LogFactory.getLog(StubRunnerExecutor.class);

	private final AvailablePortScanner portScanner;

	private final MessageVerifierSender<?> messageVerifierSender;

	private final List<HttpServerStub> serverStubs;

	private @Nullable StubServer stubServer;

	private final YamlContractConverter yamlContractConverter = new YamlContractConverter();

	StubRunnerExecutor(AvailablePortScanner portScanner, MessageVerifierSender<?> messageVerifierSender,
			List<HttpServerStub> serverStubs) {
		this.portScanner = portScanner;
		this.messageVerifierSender = messageVerifierSender;
		this.serverStubs = serverStubs;
	}

	StubRunnerExecutor(AvailablePortScanner portScanner, List<HttpServerStub> serverStubs) {
		this(portScanner, new NoOpStubMessages(), serverStubs);
	}

	StubRunnerExecutor(AvailablePortScanner portScanner) {
		this(portScanner, new NoOpStubMessages(), new ArrayList<>());
	}

	private StubServer requireStubServer() {
		StubServer server = this.stubServer;
		if (server == null) {
			throw new IllegalStateException("StubServer not started. Call runStubs() first.");
		}
		return server;
	}

	RunningStubs runStubs(StubRunnerOptions stubRunnerOptions, StubRepository repository,
			StubConfiguration stubConfiguration) {
		if (this.stubServer != null) {
			if (log.isDebugEnabled()) {
				log.debug("Returning cached version of stubs [" + stubConfiguration.toColonSeparatedDependencyNotation()
						+ "]");
			}
			return runningStubs();
		}
		HttpServerStubConfigurer configurer;
		try {
			configurer = stubRunnerOptions.getHttpServerStubConfigurer().getDeclaredConstructor().newInstance();
		}
		catch (Exception ex) {
			throw new IllegalStateException("Cannot instantiate " + stubRunnerOptions.getHttpServerStubConfigurer(),
					ex);
		}
		startStubServers(configurer, stubRunnerOptions, stubConfiguration, repository);
		RunningStubs runningCollaborators = runningStubs();
		log.info("All stubs are now running " + runningCollaborators.toString());
		return runningCollaborators;
	}

	private RunningStubs runningStubs() {
		return new RunningStubs(
				Collections.singletonMap(requireStubServer().getStubConfiguration(), requireStubServer().getPort()));
	}

	void shutdown() {
		if (this.stubServer != null) {
			this.stubServer.stop();
		}
	}

	String registeredMappings() {
		return requireStubServer().registeredMappings();
	}

	@Override
	public URL findStubUrl(@Nullable String groupId, String artifactId) {
		URL url = null;
		if (groupId == null) {
			url = returnStubUrlIfMatches(requireStubServer().stubConfiguration.artifactId.equals(artifactId));
		}
		if (url == null) {
			url = returnStubUrlIfMatches(requireStubServer().stubConfiguration.artifactId.equals(artifactId)
					&& requireStubServer().stubConfiguration.groupId.equals(groupId));
		}
		if (url == null) {
			throw new StubNotFoundException(groupId, artifactId);
		}
		return url;
	}

	@Override
	public URL findStubUrl(String ivyNotation) {
		String[] splitString = ivyNotation.split(":", -1);
		if (splitString.length > 4) {
			throw new IllegalArgumentException(
					"[" + ivyNotation + "] is an invalid notation. Pass [groupId]:artifactId[:version][:classifier].");
		}
		else if (splitString.length == 1) {
			return findStubUrl(null, splitString[0]);
		}
		else if (splitString.length == 2) {
			return findStubUrl(splitString[0], splitString[1]);
		}
		else if (splitString.length == 3) {
			URL url = findStubUrl(groupIdArtifactVersionMatches(splitString));
			if (url != null) {
				return url;
			}
			throw new StubNotFoundException(ivyNotation);
		}
		URL url = findStubUrl(groupIdArtifactVersionMatches(splitString) && classifierMatches(splitString));
		if (url != null) {
			return url;
		}
		throw new StubNotFoundException(ivyNotation);
	}

	private boolean classifierMatches(String[] splitString) {
		return requireStubServer().stubConfiguration.classifier.equals(splitString[3]);
	}

	private boolean groupIdArtifactVersionMatches(String[] splitString) {
		return requireStubServer().stubConfiguration.groupId.equals(splitString[0])
				&& requireStubServer().stubConfiguration.artifactId.equals(splitString[1])
				&& requireStubServer().stubConfiguration.version.equals(splitString[2]);
	}

	private @Nullable URL findStubUrl(boolean condition) {
		return returnStubUrlIfMatches(condition);
	}

	@Override
	public RunningStubs findAllRunningStubs() {
		return new RunningStubs(
				Collections.singletonMap(requireStubServer().stubConfiguration, requireStubServer().getPort()));
	}

	@Override
	public Map<StubConfiguration, Collection<Contract>> getContracts() {
		return Collections.singletonMap(requireStubServer().stubConfiguration, requireStubServer().getContracts());
	}

	@Override
	public boolean trigger(String ivyNotationAsString, String labelName) {
		Collection<Contract> matchingContracts = new ArrayList<>();
		for (Entry<StubConfiguration, Collection<Contract>> it : getContracts().entrySet()) {
			if (it.getKey().groupIdAndArtifactMatches(ivyNotationAsString)) {
				matchingContracts.addAll(it.getValue());
			}
		}
		return triggerForDsls(matchingContracts, labelName);
	}

	@Override
	public boolean trigger(String labelName) {
		Collection<Contract> matchingContracts = new ArrayList<>();
		for (Collection<Contract> it : getContracts().values()) {
			matchingContracts.addAll(it);
		}
		return triggerForDsls(matchingContracts, labelName);
	}

	private boolean triggerForDsls(Collection<Contract> dsls, String labelName) {
		Collection<Contract> matchingDsls = new ArrayList<>();
		for (Contract contract : dsls) {
			if (labelName.equals(contract.getLabel()) && contract.getOutputMessage() != null) {
				matchingDsls.add(contract);
			}
		}
		if (matchingDsls.isEmpty()) {
			return false;
		}
		for (Contract contract : matchingDsls) {
			sendMessage(contract);
		}
		return true;
	}

	@Override
	public boolean trigger() {
		Collection<Contract> matchingContracts = new ArrayList<>();
		for (Collection<Contract> it : getContracts().values()) {
			for (Contract contract : it) {
				if (contract.getOutputMessage() != null) {
					matchingContracts.add(contract);
				}
			}
		}
		if (matchingContracts.isEmpty()) {
			return false;
		}
		for (Contract contract : matchingContracts) {
			sendMessage(contract);
		}
		return true;
	}

	@Override
	public Map<String, Collection<String>> labels() {
		Map<String, Collection<String>> labels = new LinkedHashMap<>();
		for (Entry<StubConfiguration, Collection<Contract>> it : getContracts().entrySet()) {
			Collection<String> values = new ArrayList<>();
			for (Contract contract : it.getValue()) {
				if (contract.getLabel() != null) {
					values.add(contract.getLabel());
				}
			}
			labels.put(it.getKey().toColonSeparatedDependencyNotation(), values);
		}
		return labels;
	}

	private void sendMessage(Contract contractDsl) {
		OutputMessage outputMessage = contractDsl.getOutputMessage();
		if (outputMessage == null) {
			return;
		}
		@Nullable DslProperty<?> body = outputMessage.getBody();
		@Nullable Headers headers = outputMessage.getHeaders();
		List<YamlContract> yamlContracts = this.yamlContractConverter.convertTo(Collections.singleton(contractDsl));
		YamlContract contract = yamlContracts.get(0);
		setMessageType(contract, ContractVerifierMessageMetadata.MessageType.OUTPUT);

		Object payload = null;
		if (body != null && body.getClientValue() instanceof FromFileProperty fromFile) {
			if (fromFile.isByte()) {
				payload = fromFile.asBytes();
			}
			else {
				payload = fromFile.asString();
			}
		}
		else if (isAvroContract(contract)) {
			log.info("Avro contract detected — passing raw body as Map, skipping JSON serialization");
			if (body != null) {
				Object clientValue = body.getClientValue();
				if (clientValue != null) {
					payload = BodyExtractor.extractClientValueFromStructuredBody(clientValue);
				}
			}
		}
		else {
			Object clientValue = (body != null) ? body.getClientValue() : null;
			if (clientValue != null) {
				payload = new JsonMapper().writeValueAsString(BodyExtractor.extractClientValueFromBody(clientValue));
			}
			else {
				// No body — serialize as JSON null (matches the previous
				// JsonOutput.toJson(null) behavior)
				payload = "null";
			}
		}

		if (payload == null) {
			// Avro contract with null body — nothing to send
			return;
		}
		Map<String, Object> headersMap = (headers != null) ? headers.asStubSideMap() : Collections.emptyMap();
		@Nullable DslProperty<String> sentTo = outputMessage.getSentTo();
		if (sentTo == null) {
			throw new IllegalStateException(
					"Output message sentTo must not be null in contract: " + contractDsl.getLabel());
		}
		String destination = sentTo.getClientValue();
		if (destination == null) {
			throw new IllegalStateException(
					"Output message sentTo client value must not be null in contract: " + contractDsl.getLabel());
		}
		this.messageVerifierSender.send(payload, headersMap, destination, contract);
	}

	private boolean isFromFileProperty(@Nullable final DslProperty<?> body) {
		return body != null && body.getClientValue() instanceof FromFileProperty;
	}

	private boolean isAvroContract(final YamlContract contract) {
		if (contract == null || contract.metadata == null) {
			return false;
		}
		Object kafkaMeta = contract.metadata.get("kafka");
		if (!(kafkaMeta instanceof Map)) {
			return false;
		}
		Object avroMeta = ((Map<String, Object>) kafkaMeta).get("avro");
		if (!(avroMeta instanceof Map)) {
			return false;
		}
		return ((Map<String, Object>) avroMeta).get("schema") != null;
	}

	private void setMessageType(YamlContract contract, ContractVerifierMessageMetadata.MessageType output) {
		contract.metadata.put(ContractVerifierMessageMetadata.METADATA_KEY,
				new ContractVerifierMessageMetadata(output));
	}

	private @Nullable URL returnStubUrlIfMatches(boolean condition) {
		return condition ? requireStubServer().getStubUrl() : null;
	}

	private StubServer startStubServers(HttpServerStubConfigurer configurer, final StubRunnerOptions stubRunnerOptions,
			final StubConfiguration stubConfiguration, StubRepository repository) {
		final List<File> mappings = repository.getStubs();
		final Collection<Contract> contracts = repository.contracts;
		Integer port = stubRunnerOptions.port(stubConfiguration);
		boolean randomPort = randomPort(port);
		HttpServerStubConfiguration configuration = new HttpServerStubConfiguration(configurer, stubRunnerOptions,
				stubConfiguration, port, randomPort);
		if (!hasRequest(contracts) && mappings.isEmpty()) {
			if (log.isDebugEnabled()) {
				log.debug("There are no HTTP related contracts. Won't start any servers");
			}
			this.stubServer = new StubServer(stubConfiguration, mappings, contracts, new NoOpHttpServerStub())
				.start(configuration);
			return this.stubServer;
		}
		if (!randomPort) {
			this.stubServer = new StubServer(stubConfiguration, mappings, contracts, httpServerStub())
				.start(configuration);
		}
		else {
			this.stubServer = this.portScanner.tryToExecuteWithFreePort(new PortCallback<StubServer>() {
				@Override
				public StubServer call(int availablePort) {
					return new StubServer(stubConfiguration, mappings, contracts, httpServerStub())
						.start(new HttpServerStubConfiguration(configurer, stubRunnerOptions, stubConfiguration,
								availablePort, true));
				}
			});
		}
		STUB_SERVERS.add(this.stubServer);
		return this.stubServer;
	}

	private boolean randomPort(@Nullable Integer port) {
		return (port == null) || (port == 0);
	}

	private boolean hasRequest(Collection<Contract> contracts) {
		if (contracts.isEmpty()) {
			return false;
		}
		for (Contract contract : contracts) {
			if (contract.getRequest() != null) {
				return true;
			}
		}
		return false;
	}

	private HttpServerStub httpServerStub() {
		// the default impl is the WireMock one
		if (this.serverStubs.isEmpty()) {
			return new WireMockHttpServerStub();
		}
		// first one wins
		return this.serverStubs.get(0);
	}

}
