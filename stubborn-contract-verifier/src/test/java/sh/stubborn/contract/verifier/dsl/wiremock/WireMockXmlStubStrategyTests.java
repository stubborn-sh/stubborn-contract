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

package sh.stubborn.contract.verifier.dsl.wiremock;

import com.github.tomakehurst.wiremock.matching.StringValuePattern;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.internal.RegexPatterns;
import sh.stubborn.contract.verifier.file.ContractMetadata;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link WireMockXmlStubStrategy}.
 *
 * @author Olga Maciaszek-Sharma
 */
class WireMockXmlStubStrategyTests implements WireMockStubVerifier {

	@Test
	void should_index_repeated_parent_elements_so_the_stub_matches_its_own_request() {
		String sitemap = "<urlset><url><loc>https://a</loc></url><url><loc>https://b</loc></url>"
				+ "<url><loc>https://c</loc></url></urlset>";
		Contract contractDsl = Contract.make((c) -> {
			c.request((r) -> {
				r.method("POST");
				r.urlPath("/sitemap");
				r.body(sitemap);
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
			c.response((r) -> r.status(r.OK()));
		});
		StubMapping wireMockStub = new WireMockStubStrategy("Test",
				new ContractMetadata(null, false, 0, null, contractDsl), contractDsl)
			.toWireMockClientStub();
		stubMappingIsValidWireMockStub(wireMockStub);
		String stub = wireMockStub.toString().replaceAll("\\s", "");
		assertThat(stub).contains("\"expression\":\"/urlset/url[2]/loc/text()\",\"equalTo\":\"https://b\"")
			.contains("\"expression\":\"/urlset/url[3]/loc/text()\",\"equalTo\":\"https://c\"")
			.doesNotContain("loc[2]")
			.doesNotContain("\"equalTo\":\"\"");
		assertThat(wireMockStub.getRequest().getBodyPatterns())
			.allSatisfy((pattern) -> assertThat(((StringValuePattern) pattern).match(sitemap).isExactMatch())
				.as(pattern.toString())
				.isTrue());
	}

	@ParameterizedTest
	@ValueSource(strings = { "<order xmlns='urn:orders'><id>1</id></order>",
			"<envelope><order xmlns='urn:orders' status='new'><id>1</id></order></envelope>",
			"<o:order xmlns:o='urn:orders'><o:id>1</o:id></o:order>",
			"<o:order xmlns:o='urn:orders'><line xmlns='urn:lines'><id>1</id><o:sku>2</o:sku></line></o:order>",
			"<order xmlns='urn:orders' xmlns:x='urn:x' x:status='new'><id>1</id></order>" })
	void should_match_its_own_request_when_the_body_uses_namespaces(String body) {
		StubMapping stub = stubReadFromJson(xmlRequestContract(body));

		assertThat(matchesBody(stub, body)).as(stub.toString()).isTrue();
		assertThat(matchesBody(stub, body.replace("urn:orders", "urn:other"))).as(stub.toString()).isFalse();
		assertThat(matchesBody(stub, body.replace(">1<", ">9<"))).as(stub.toString()).isFalse();
	}

	@Test
	void should_match_a_body_matcher_that_selects_by_namespace() {
		String body = "<order xmlns='urn:orders'><id>1</id></order>";
		Contract contract = xmlRequestContract(body);
		contract.getRequest()
			.bodyMatchers((m) -> m.xPath("/*[local-name()='order' and namespace-uri()='urn:orders']/*/text()",
					m.byRegex("[0-9]")));

		StubMapping stub = stubReadFromJson(contract);

		assertThat(matchesBody(stub, body.replace(">1<", ">9<"))).as(stub.toString()).isTrue();
		assertThat(matchesBody(stub, body.replace(">1<", ">x<"))).as(stub.toString()).isFalse();
	}

	@Test
	void should_not_write_namespaces_for_a_body_without_any() {
		StubMapping stub = stubReadFromJson(xmlRequestContract("<order><id>1</id></order>"));

		assertThat(stub.toString()).doesNotContain("xPathNamespaces");
	}

	private Contract xmlRequestContract(String body) {
		return Contract.make((c) -> {
			c.request((r) -> {
				r.method("POST");
				r.urlPath("/orders");
				r.body(body);
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
			c.response((r) -> r.status(r.OK()));
		});
	}

	private StubMapping stubReadFromJson(Contract contract) {
		StubMapping stub = new WireMockStubStrategy("Test", new ContractMetadata(null, false, 0, null, contract),
				contract)
			.toWireMockClientStub();
		return StubMapping.buildFrom(stub.toString());
	}

	private boolean matchesBody(StubMapping stub, String body) {
		return stub.getRequest()
			.getBodyPatterns()
			.stream()
			.allMatch((pattern) -> ((StringValuePattern) pattern).match(body).isExactMatch());
	}

	@Test
	void should_generate_stubs_with_plain_xml_request_body() {
		Contract contractDsl = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.urlPath("/get");
				r.body("\n<test>\n<duck type='xtype'>123</duck>\n<alpha>abc</alpha>\n<list>\n"
						+ "<elem>abc</elem>\n<elem>def</elem>\n<elem>ghi</elem>\n</list>\n"
						+ "<number>123</number>\n<aBoolean>true</aBoolean>\n<date>2017-01-01</date>\n"
						+ "<dateTime>2017-01-01T01:23:45</dateTime>\n<time>01:02:34</time>\n"
						+ "<valueWithoutAMatcher>foo</valueWithoutAMatcher>\n"
						+ "<valueWithTypeMatch>string</valueWithTypeMatch>\n"
						+ "<key><complex>foo</complex></key>\n</test>");
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
			c.response((r) -> {
				r.status(r.OK());
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
		});
		StubMapping wireMockStub = new WireMockStubStrategy("Test",
				new ContractMetadata(null, false, 0, null, contractDsl), contractDsl)
			.toWireMockClientStub();
		stubMappingIsValidWireMockStub(wireMockStub);
		String stub = wireMockStub.toString().replaceAll("\n", "").replaceAll("\r", "").replaceAll(" ", "");
		assertThat(stub).contains("""
				"bodyPatterns": [
				    {
				      "matchesXPath": {
				        "expression": "/test/duck/text()",
				        "equalTo": "123"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/alpha/text()",
				        "equalTo": "abc"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/list/elem/text()",
				        "equalTo": "abc"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/list/elem[2]/text()",
				        "equalTo": "def"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/list/elem[3]/text()",
				        "equalTo": "ghi"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/number/text()",
				        "equalTo": "123"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/aBoolean/text()",
				        "equalTo": "true"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/date/text()",
				        "equalTo": "2017-01-01"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/dateTime/text()",
				        "equalTo": "2017-01-01T01:23:45"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/time/text()",
				        "equalTo": "01:02:34"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/valueWithoutAMatcher/text()",
				        "equalTo": "foo"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/valueWithTypeMatch/text()",
				        "equalTo": "string"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/key/complex/text()",
				        "equalTo": "foo"
				      }
				    },
				    {
				      "matchesXPath": {
				        "expression": "/test/duck/@type",
				        "equalTo": "xtype"
				      }
				      }]
				""".replaceAll("\n", "").replaceAll("\r", "").replaceAll(" ", ""));
	}

	@Test
	void should_generate_stubs_with_request_body_matchers() {
		Contract contractDsl = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.urlPath("/get");
				r.body("\n<test>\n<duck type='xtype'>123</duck>\n<alpha>abc</alpha>\n<number>123</number>\n"
						+ "<aBoolean>true</aBoolean>\n<date>2017-01-01</date>\n"
						+ "<dateTime>2017-01-01T01:23:45</dateTime>\n<time>01:02:34</time>\n"
						+ "<valueWithoutAMatcher>foo</valueWithoutAMatcher>\n"
						+ "<valueWithTypeMatch>string</valueWithTypeMatch>\n"
						+ "<key><complex>foo</complex></key>\n</test>");
				r.bodyMatchers((m) -> {
					m.xPath("/test/duck/text()", m.byRegex("[0-9]{3}"));
					m.xPath("/test/duck/text()", m.byEquality());
					m.xPath("/test/alpha/text()", m.byRegex(RegexPatterns.onlyAlphaUnicode()));
					m.xPath("/test/alpha/text()", m.byEquality());
					m.xPath("/test/number/text()", m.byRegex(RegexPatterns.number()));
					m.xPath("/test/aBoolean/text()", m.byRegex(RegexPatterns.anyBoolean()));
					m.xPath("/test/date/text()", m.byDate());
					m.xPath("/test/dateTime/text()", m.byTimestamp());
					m.xPath("/test/time/text()", m.byTime());
					m.xPath("/test/*/complex/text()", m.byEquality());
					m.xPath("/test/duck/@type", m.byEquality());
				});
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
			c.response((r) -> {
				r.status(r.OK());
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
		});
		StubMapping wireMockStub = new WireMockStubStrategy("Test",
				new ContractMetadata(null, false, 0, null, contractDsl), contractDsl)
			.toWireMockClientStub();
		stubMappingIsValidWireMockStub(wireMockStub);
		assertThat(wireMockStub.toString().replaceAll("\n", "").replaceAll("\r", "").replaceAll(" ", "")).contains(
				"""
						  matchesXPath" : {
						    "expression" : "/test/duck/text()",
						    "matches" : "[0-9]{3}"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/duck/text()",
						    "equalTo" : "123"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/alpha/text()",
						    "matches" : "[\\\\p{L}]*"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/alpha/text()",
						    "equalTo" : "abc"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/number/text()",
						    "matches" : "-?(\\\\d*\\\\.\\\\d+|\\\\d+)"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/aBoolean/text()",
						    "matches" : "(true|false)"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/date/text()",
						    "matches" : "(\\\\d\\\\d\\\\d\\\\d)-(0[1-9]|1[012])-(0[1-9]|[12][0-9]|3[01])"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/dateTime/text()",
						    "matches" : "([0-9]{4})-(1[0-2]|0[1-9])-(3[01]|0[1-9]|[12][0-9])T(2[0-3]|[01][0-9]):([0-5][0-9]):([0-5][0-9])"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/time/text()",
						    "matches" : "(2[0-3]|[01][0-9]):([0-5][0-9]):([0-5][0-9])"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/*/complex/text()",
						    "equalTo" : "foo"
						  }
						}, {
						  "matchesXPath" : {
						    "expression" : "/test/duck/@type",
						    "equalTo" : "xtype"
						  }
						}"""
					.replaceAll("\n", "")
					.replaceAll("\r", "")
					.replaceAll(" ", ""));
	}

	@Test
	void should_generate_stubs_with_both_xml_and_body_matchers_in_request() {
		Contract contractDsl = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.urlPath("/get");
				r.body("\n<test>\n<duck type='xtype'>123</duck>\n<alpha>abc</alpha>\n<number>123</number>\n</test>");
				r.bodyMatchers((m) -> {
					m.xPath("/test/duck/text()", m.byEquality());
					m.xPath("/test/number/text()", m.byRegex(RegexPatterns.number()));
				});
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
			c.response((r) -> {
				r.status(r.OK());
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
		});
		StubMapping wireMockStub = new WireMockStubStrategy("Test",
				new ContractMetadata(null, false, 0, null, contractDsl), contractDsl)
			.toWireMockClientStub();
		stubMappingIsValidWireMockStub(wireMockStub);
		assertThat(wireMockStub.toString().replaceAll("\n", "").replaceAll("\r", "").replaceAll(" ", "")).contains("""
				   "bodyPatterns" : [ {
				      "matchesXPath": {
				        "expression": "/test/alpha/text()",
				        "equalTo": "abc"
				      }
				    }, {
				      "matchesXPath" : {
				        "expression" : "/test/duck/@type",
				        "equalTo" : "xtype"
				      }
				    }, {
				      "matchesXPath": {
				        "expression": "/test/duck/text()",
				        "equalTo": "123"
				      }
				    }, {
				      "matchesXPath": {
				        "expression": "/test/number/text()",
				        "matches" : "-?(\\\\d*\\\\.\\\\d+|\\\\d+)"
				      }
				    } ]
				}
				""".replaceAll("\n", "").replaceAll("\r", "").replaceAll(" ", ""));
	}

	@Test
	void should_generate_stubs_with_response_body_matchers() {
		Contract contractDsl = Contract.make((c) -> {
			c.request((r) -> {
				r.method("GET");
				r.urlPath("/get");
				r.headers((h) -> h.contentType(h.applicationXml()));
			});
			c.response((r) -> {
				r.status(r.OK());
				r.headers((h) -> h.contentType(h.applicationXml()));
				r.body("\n<test>\n<duck type='xtype'>123</duck>\n<alpha>abc</alpha>\n<list>\n"
						+ "<elem>abc</elem>\n<elem>def</elem>\n<elem>ghi</elem>\n</list>\n"
						+ "<number>123</number>\n<aBoolean>true</aBoolean>\n<date>2017-01-01</date>\n"
						+ "<dateTime>2017-01-01T01:23:45</dateTime>\n<time>01:02:34</time>\n"
						+ "<valueWithoutAMatcher>foo</valueWithoutAMatcher>\n"
						+ "<valueWithTypeMatch>string</valueWithTypeMatch>\n"
						+ "<key><complex>foo</complex></key>\n</test>");
				r.bodyMatchers((m) -> {
					m.xPath("/test/duck/text()", m.byRegex("[0-9]{3}"));
					m.xPath("/test/duck/text()", m.byEquality());
					m.xPath("/test/alpha/text()", m.byRegex(RegexPatterns.onlyAlphaUnicode()));
					m.xPath("/test/alpha/text()", m.byEquality());
					m.xPath("/test/number/text()", m.byRegex(RegexPatterns.number()));
					m.xPath("/test/aBoolean/text()", m.byRegex(RegexPatterns.anyBoolean()));
					m.xPath("/test/date/text()", m.byDate());
					m.xPath("/test/dateTime/text()", m.byTimestamp());
					m.xPath("/test/time/text()", m.byTime());
					m.xPath("/test/*/complex/text()", m.byEquality());
					m.xPath("/test/duck/@type", m.byEquality());
				});
			});
		});
		StubMapping wireMockStub = new WireMockStubStrategy("Test",
				new ContractMetadata(null, false, 0, null, contractDsl), contractDsl)
			.toWireMockClientStub();
		assertThat(wireMockStub.toString())
			.contains("\\n<test>\\n<duck type='xtype'>123</duck>" + "\\n<alpha>abc</alpha>\\n<list>\\n<elem>abc</elem>"
					+ "\\n<elem>def</elem>" + "\\n<elem>ghi</elem>\\n</list>\\n<number>123</number>"
					+ "\\n<aBoolean>true</aBoolean>\\n<date>2017-01-01</date>"
					+ "\\n<dateTime>2017-01-01T01:23:45</dateTime>\\n<time>01:02:34</time>"
					+ "\\n<valueWithoutAMatcher>foo</valueWithoutAMatcher>"
					+ "\\n<valueWithTypeMatch>string</valueWithTypeMatch>"
					+ "\\n<key><complex>foo</complex></key>\\n</test>");
	}

}
