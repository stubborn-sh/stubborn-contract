/*
 * Copyright 2018-present the original author or authors.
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

package sh.stubborn.contract.verifier.util.xml;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import sh.stubborn.contract.spec.internal.BodyMatcher;
import sh.stubborn.contract.spec.internal.BodyMatchers;
import sh.stubborn.contract.spec.internal.MatchingType;
import sh.stubborn.contract.spec.internal.MatchingTypeValue;
import sh.stubborn.contract.spec.internal.PathBodyMatcher;

/**
 * Converts XML into a collection of XPath expressions.
 *
 * @author Olga Maciaszek-Sharma
 * @author Chris Bono
 * @since 1.0.0
 */
public class XmlToXPathsConverter {

	private static final String DEFAULT_NAMESPACE_PREFIX = "defaultNs";

	private XmlToXPathsConverter() {
	}

	private static TransformerFactory hardenedTransformerFactory() {
		TransformerFactory factory = TransformerFactory.newInstance();
		factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
		factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
		return factory;
	}

	public static Object removeMatchingXPaths(Object body, @Nullable BodyMatchers bodyMatchers) {
		try {
			XPath xPath = XPathFactory.newInstance().newXPath();
			DocumentBuilderFactory builderFactory = DocumentBuilderFactory.newInstance();
			// Reject DOCTYPE declarations outright, which prevents XML external entity
			// (XXE) attacks since external entities require a DTD.
			builderFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			builderFactory.setNamespaceAware(true);
			DocumentBuilder documentBuilder = builderFactory.newDocumentBuilder();
			Document parsedXml = documentBuilder.parse(new InputSource(new StringReader(body.toString())));
			Node documentElement = parsedXml.getDocumentElement();
			xPath.setNamespaceContext(new DOMNamespaceContext(documentElement));
			// Groovy: bodyMatchers?.matchers()?.each { ... } — skip when either is null.
			List<BodyMatcher> matchers = (bodyMatchers != null) ? bodyMatchers.matchers() : null;
			if (matchers != null) {
				for (BodyMatcher matcher : matchers) {
					NodeList nodes = (NodeList) xPath.evaluate(matcher.path(), documentElement, XPathConstants.NODESET);
					for (int i = 0; i < nodes.getLength(); i++) {
						removeNode(nodes.item(i));
					}
				}
			}
			parsedXml.normalizeDocument();
			return xmlToString(parsedXml);
		}
		catch (ParserConfigurationException | SAXException | IOException | XPathExpressionException ex) {
			throw sneakyThrow(ex);
		}
	}

	public static String retrieveValue(BodyMatcher matcher, Object body) {
		Object value = matcher.value();
		// Groovy `!matcher.value()` used Groovy truthiness (null / empty / zero / false).
		if (matcher.matchingType() == MatchingType.EQUALITY || isFalsy(value)) {
			return retrieveValueFromBody(matcher.path(), body);
		}
		return Objects.requireNonNull(value).toString();
	}

	/**
	 * Reproduces Groovy truthiness for the values a {@link BodyMatcher} may hold: null,
	 * an empty {@link CharSequence}/{@link Collection}/{@link Map}, a zero
	 * {@link Number}, or {@link Boolean#FALSE} are all "falsy".
	 * @param value value to inspect
	 * @return {@code true} if the value is "falsy" by Groovy truthiness rules
	 */
	private static boolean isFalsy(@Nullable Object value) {
		if (value == null) {
			return true;
		}
		if (value instanceof CharSequence text) {
			return text.length() == 0;
		}
		if (value instanceof Collection<?> collection) {
			return collection.isEmpty();
		}
		if (value instanceof Map<?, ?> map) {
			return map.isEmpty();
		}
		if (value instanceof Number number) {
			return number.doubleValue() == 0;
		}
		if (value instanceof Boolean bool) {
			return !bool;
		}
		return false;
	}

	public static String retrieveValueFromBody(String path, Object body) {
		return getNodeValue(path, body);
	}

	private static String getNodeValue(String path, Object body) {
		try {
			XPath xPath = XPathFactory.newInstance().newXPath();
			DocumentBuilderFactory builderFactory = DocumentBuilderFactory.newInstance();
			// Reject DOCTYPE declarations outright, which prevents XML external entity
			// (XXE) attacks since external entities require a DTD.
			builderFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			builderFactory.setNamespaceAware(true);
			DocumentBuilder documentBuilder = builderFactory.newDocumentBuilder();
			Document parsedXml = documentBuilder.parse(new InputSource(new StringReader(body.toString())));
			Node documentElement = parsedXml.getDocumentElement();
			xPath.setNamespaceContext(new DOMNamespaceContext(documentElement));
			return xPath.evaluate(path, documentElement);
		}
		catch (ParserConfigurationException | SAXException | IOException | XPathExpressionException ex) {
			throw sneakyThrow(ex);
		}
	}

	private static void removeNode(@Nullable Node node) {
		if (node != null) {
			if (isValueNode(node)) {
				Node parentNode = node.getParentNode();
				if (parentNode != null) {
					parentNode.removeChild(node);
				}
			}
			else {
				removeNode(node.getParentNode());
			}
		}
	}

	private static boolean isValueNode(Node node) {
		short nodeType = node.getNodeType();
		return nodeType == Node.TEXT_NODE || nodeType == Node.CDATA_SECTION_NODE || nodeType == Node.COMMENT_NODE
				|| nodeType == Node.DOCUMENT_TYPE_NODE || nodeType == Node.PROCESSING_INSTRUCTION_NODE
				|| nodeType == Node.NOTATION_NODE;
	}

	private static boolean isAttributeNode(Node node) {
		return Node.ATTRIBUTE_NODE == node.getNodeType();
	}

	private static String xmlToString(Node parsedXml) {
		try {
			Transformer transformer = hardenedTransformerFactory().newTransformer();
			StringWriter writer = new StringWriter();
			StreamResult result = new StreamResult(writer);
			transformer.transform(new DOMSource(parsedXml), result);
			return writer.toString();
		}
		catch (TransformerException ex) {
			throw sneakyThrow(ex);
		}
	}

	/**
	 * Returns the namespaces an XPath engine needs to evaluate the XPaths of
	 * {@link #mapToMatchers(Object)} against the given XML. WireMock only parses a
	 * request body with namespace support when a stub lists at least one namespace, so a
	 * body that declares nothing but default namespaces yields one of those under a
	 * made-up prefix.
	 * @param xml the XML body
	 * @return namespace URIs by prefix, empty when the XML uses no namespaces
	 */
	public static Map<String, String> namespaces(Object xml) {
		try {
			DocumentBuilderFactory builderFactory = DocumentBuilderFactory.newInstance();
			// Reject DOCTYPE declarations outright, which prevents XML external entity
			// (XXE) attacks since external entities require a DTD.
			builderFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			builderFactory.setNamespaceAware(true);
			Document parsedXml = builderFactory.newDocumentBuilder()
				.parse(new InputSource(new StringReader(xml.toString())));
			Map<String, String> namespaces = new DOMNamespaceContext(parsedXml.getDocumentElement())
				.namespacesByPrefix();
			if (namespaces.isEmpty()) {
				String defaultNamespace = firstDefaultNamespace(parsedXml);
				if (defaultNamespace != null) {
					namespaces.put(DEFAULT_NAMESPACE_PREFIX, defaultNamespace);
				}
			}
			return namespaces;
		}
		catch (ParserConfigurationException | SAXException | IOException ex) {
			throw sneakyThrow(ex);
		}
	}

	private static @Nullable String firstDefaultNamespace(Document xml) {
		NodeList elements = xml.getElementsByTagName("*");
		for (int i = 0; i < elements.getLength(); i++) {
			String defaultNamespace = getDefaultXmlnsDeclarationOnNodeIfExists(elements.item(i));
			if (StringUtils.isNotBlank(defaultNamespace)) {
				return defaultNamespace;
			}
		}
		return null;
	}

	public static List<BodyMatcher> mapToMatchers(Object xml) {
		try {
			DocumentBuilderFactory builderFactory = DocumentBuilderFactory.newInstance();
			// Reject DOCTYPE declarations outright, which prevents XML external entity
			// (XXE) attacks since external entities require a DTD.
			builderFactory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			builderFactory.setNamespaceAware(true);
			DocumentBuilder documentBuilder = builderFactory.newDocumentBuilder();
			Document parsedXml = documentBuilder.parse(new InputSource(new StringReader(xml.toString())));
			List<List<Node>> valueNodes = getValueNodesWithParents(parsedXml);
			List<BodyMatcher> matchers = new ArrayList<>();
			for (List<Node> valueNode : valueNodes) {
				NodePath nodePath = new NodePath(valueNode);
				if (!isPathToDefaultXmlnsAttributeNode(nodePath)) {
					matchers.add(new PathBodyMatcher(buildXPath(nodePath.fromChildToParents()),
							new MatchingTypeValue(MatchingType.EQUALITY, nodePath.path.get(0).getNodeValue())));
				}
			}
			return matchers;
		}
		catch (ParserConfigurationException | SAXException | IOException ex) {
			throw sneakyThrow(ex);
		}
	}

	public static boolean isPathToDefaultXmlnsAttributeNode(@Nullable NodePath nodePath) {
		if (nodePath == null) {
			return false;
		}
		Node node = nodePath.path.get(0);
		return isAttributeNode(node) && "xmlns".equals(node.getNodeName());
	}

	/**
	 * Builds an XPath for the given root-to-leaf list of nodes. Every element step that
	 * is not the first of its same-named siblings gets a positional predicate, so that
	 * repeated sibling elements (e.g. {@code <url>} entries of a sitemap) are addressed
	 * on the element that actually repeats ({@code /urlset/url[2]/loc/text()}) rather
	 * than on the leaf.
	 * @param nodes nodes from the document element down to the value node
	 * @return the XPath expression
	 */
	public static String buildXPath(@Nullable List<Node> nodes) {
		XmlVerifiable xmlVerifiable = XPathBuilder.builder();
		// Groovy `if (!nodes)` was truthy-false for both null and empty.
		if (nodes == null || nodes.isEmpty()) {
			return xmlVerifiable.xPath();
		}
		for (Node node : nodes.subList(0, nodes.size() - 1)) {
			if (node instanceof Attr attribute) {
				xmlVerifiable = processNode(xmlVerifiable, attribute);
			}
			else {
				xmlVerifiable = processNode(xmlVerifiable, node);
				int position = positionAmongSameNamedSiblings(node);
				if (position != 1) {
					xmlVerifiable = xmlVerifiable.index(position);
				}
			}
		}
		Node closingNode = nodes.get(nodes.size() - 1);
		if (closingNode instanceof Attr attribute) {
			xmlVerifiable = processNode(xmlVerifiable, attribute);
		}
		else {
			xmlVerifiable = xmlVerifiable.text();
		}
		return xmlVerifiable.xPath();
	}

	/**
	 * Builds an XPath for the given root-to-leaf list of nodes.
	 * @param nodes nodes from the document element down to the value node
	 * @param index ignored - positional predicates are now derived from the DOM for every
	 * element step
	 * @return the XPath expression
	 * @deprecated use {@link #buildXPath(List)}; the leaf-level index produced wrong
	 * XPaths for repeated parent elements
	 */
	@Deprecated
	public static String buildXPath(@Nullable List<Node> nodes, int index) {
		return buildXPath(nodes);
	}

	private static int positionAmongSameNamedSiblings(Node node) {
		int position = 1;
		Node sibling = node.getPreviousSibling();
		while (sibling != null) {
			if (sibling.getNodeType() == Node.ELEMENT_NODE
					&& Objects.equals(sibling.getNodeName(), node.getNodeName())) {
				position++;
			}
			sibling = sibling.getPreviousSibling();
		}
		return position;
	}

	private static XmlVerifiable processNode(XmlVerifiable xmlVerifiable, Node node) {
		// If node has explicit namespace (eg '<prefix:name>') no special processing
		// needed
		if (nodeUsesExplicitNamespace(node)) {
			return xmlVerifiable.node(node.getNodeName());
		}
		// If node directly declares default ns (eg. 'xmlns=<namespace_uri>') then use
		// local
		// name and namespace uri syntax
		String defaultXmlns = getDefaultXmlnsDeclarationOnNodeIfExists(node);
		if (defaultXmlns != null) {
			return xmlVerifiable.nodeWithDefaultNamespace(node.getNodeName(), defaultXmlns);
		}
		// If node indirectly declares (via ancestor) default ns then use local name
		// syntax
		if (getDefaultXmlnsDeclarationOnAncestorsIfExists(node) != null) {
			return xmlVerifiable.nodeWithDefaultNamespace(node.getNodeName(), "");
		}
		return xmlVerifiable.node(node.getNodeName());
	}

	private static boolean nodeUsesExplicitNamespace(Node node) {
		String nodeName = node.getNodeName();
		return nodeName != null && nodeName.contains(":");
	}

	private static @Nullable String getDefaultXmlnsDeclarationOnNodeIfExists(Node node) {
		NamedNodeMap attributes = node.getAttributes();
		if (attributes == null) {
			return null;
		}
		Node namedItem = attributes.getNamedItem("xmlns");
		if (namedItem == null) {
			return null;
		}
		return namedItem.getTextContent();
	}

	private static @Nullable String getDefaultXmlnsDeclarationOnAncestorsIfExists(Node node) {
		Node current = node.getParentNode();
		while (current != null) {
			String defaultXmlns = getDefaultXmlnsDeclarationOnNodeIfExists(current);
			if (defaultXmlns != null) {
				return defaultXmlns;
			}
			current = current.getParentNode();
		}
		return null;
	}

	private static XmlVerifiable processNode(XmlVerifiable xmlVerifiable, Attr attribute) {
		return xmlVerifiable.withAttribute(attribute.getNodeName());
	}

	private static List<List<Node>> getValueNodesWithParents(Node node) {
		List<List<Node>> valueNodes = new ArrayList<>();
		List<Node> attributes = new ArrayList<>();
		addValueNodes(node, valueNodes, attributes);
		for (Node attribute : attributes) {
			if (attribute instanceof Attr attr) {
				valueNodes.add(withParents(attr));
			}
			else {
				valueNodes.add(withParents(attribute));
			}
		}
		return valueNodes;
	}

	private static void addValueNodes(Node node, List<List<Node>> valueNodes, List<Node> attributes) {
		for (Node child : getChildNodesAsList(node)) {
			attributes.addAll(getAttributesAsList(child));
			if (isValueNode(child) && !StringUtils.isBlank(child.getNodeValue())) {
				valueNodes.add(withParents(child));
			}
			else {
				addValueNodes(child, valueNodes, attributes);
			}
		}
	}

	private static List<Node> getChildNodesAsList(Node node) {
		NodeList nodeList = node.getChildNodes();
		return getNodeCollectionElements(nodeList);
	}

	private static List<Node> getAttributesAsList(Node node) {
		NamedNodeMap nodeMap = node.getAttributes();
		return (nodeMap != null) ? getNodeCollectionElements(nodeMap) : new ArrayList<>();
	}

	private static List<Node> getNodeCollectionElements(NodeList nodeCollection) {
		return collectNodes(nodeCollection.getLength(), nodeCollection::item);
	}

	private static List<Node> getNodeCollectionElements(NamedNodeMap nodeCollection) {
		return collectNodes(nodeCollection.getLength(), nodeCollection::item);
	}

	private static List<Node> collectNodes(int length, IntFunction<@Nullable Node> itemFunction) {
		List<Node> nodes = new ArrayList<>();
		for (int i = 0; i < length; i++) {
			Node node = itemFunction.apply(i);
			if (node != null) {
				nodes.add(node);
			}
		}
		return nodes;
	}

	private static List<Node> withParents(Node node) {
		List<Node> nodeList = new ArrayList<>();
		nodeList.add(node);
		return addParents(node, nodeList);
	}

	private static List<Node> withParents(Attr attribute) {
		List<Node> nodeList = new ArrayList<>();
		nodeList.add(attribute);
		Node ownerNode = attribute.getOwnerElement();
		nodeList.add(ownerNode);
		return addParents(ownerNode, nodeList);
	}

	private static List<Node> addParents(Node node, List<Node> nodeList) {
		Node parentNode = node.getParentNode();
		if (parentNode != null && Node.DOCUMENT_NODE != parentNode.getNodeType()) {
			nodeList.add(parentNode);
			return addParents(parentNode, nodeList);
		}
		return nodeList;
	}

	/**
	 * Rethrows a checked exception without wrapping or declaring it, preserving the
	 * original type for callers — matching the Groovy behaviour this class was ported
	 * from (Groovy propagates checked exceptions unchecked).
	 * @param <T> the throwable type inferred at the call site
	 * @param ex the exception to rethrow
	 * @return never returns normally; declared to allow {@code throw sneakyThrow(ex)}
	 * @throws T the supplied exception, rethrown unchecked
	 */
	@SuppressWarnings("unchecked")
	private static <T extends Throwable> RuntimeException sneakyThrow(Throwable ex) throws T {
		throw (T) ex;
	}

	private static final class NodePath {

		private final List<Node> path;

		NodePath(List<Node> path) {
			this.path = path;
		}

		List<Node> fromChildToParents() {
			List<Node> reversed = new ArrayList<>(this.path);
			Collections.reverse(reversed);
			return reversed;
		}

	}

}
