package com.rahman.opennebulashard.parser;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.rahman.opennebulashard.parser.objects.NetworkSummary;
import com.rahman.opennebulashard.parser.objects.VMTemplateSummary;

public class OpenNebulaParser {

	
	public static List<NetworkSummary> parseNetworkPoolXml(String xml) {
		if (xml == null || xml.isBlank()) return new ArrayList<>();
		try {
			Document doc = parseXml(xml);
			
			XPathFactory xpf = XPathFactory.newInstance();
			XPath xpath = xpf.newXPath();
			
			NodeList networks = (NodeList)xpath.evaluate("/VNET_POOL/VNET", doc, XPathConstants.NODESET);
			
			List<NetworkSummary> out = new ArrayList<>(networks.getLength());
			
			for(int i = 0; i < networks.getLength(); i++) {
				Node networkNode = networks.item(i);
				
				NetworkSummary ns = new NetworkSummary();
				ns.id = evalInt(xpath, "ID", networkNode, -1);
				ns.name = evalString(xpath, "NAME", networkNode, null);
				ns.ip = evalString(xpath, "TEMPLATE/NETWORK_ADDRESS", networkNode, null);
				out.add(ns);
			}
			
			return out;
		} catch (Exception e) {
			System.err.println("[OpenNebulaParser] NETWORK_POOL parse failed: " + e.getClass().getSimpleName()
					+ ": " + e.getMessage());
			System.err.println("[OpenNebulaParser] NETWORK_POOL XML (first 500 chars): "
					+ (xml == null ? "null" : xml.substring(0, Math.min(500, xml.length()))));
			throw new RuntimeException("Failed to parse NETWORK_POOL XML", e);
		}
	}

    public static List<VMTemplateSummary> parseTemplatePoolXml(String xml) {
        if (xml == null || xml.isBlank()) return new ArrayList<>();
        try {
            Document doc = parseXml(xml);

            XPathFactory xpf = XPathFactory.newInstance();
            XPath xpath = xpf.newXPath();

            NodeList templates = (NodeList) xpath.evaluate("/VMTEMPLATE_POOL/VMTEMPLATE",
                    doc, XPathConstants.NODESET);

            List<VMTemplateSummary> out = new ArrayList<>(templates.getLength());

            for (int i = 0; i < templates.getLength(); i++) {
                Node vmTemplateNode = templates.item(i);

                VMTemplateSummary t = new VMTemplateSummary();
                t.id = evalInt(xpath, "ID", vmTemplateNode, -1);
                t.name = evalString(xpath, "NAME", vmTemplateNode, null);
                String vrouterStr = evalString(xpath, "TEMPLATE/VROUTER", vmTemplateNode, "NO");
                t.vrouter = "YES".equalsIgnoreCase(vrouterStr);

                out.add(t);
            }

            return out;
        } catch (Exception e) {
            System.err.println("[OpenNebulaParser] VMTEMPLATE_POOL parse failed: " + e.getClass().getSimpleName()
                    + ": " + e.getMessage());
            System.err.println("[OpenNebulaParser] VMTEMPLATE_POOL XML (first 500 chars): "
                    + (xml == null ? "null" : xml.substring(0, Math.min(500, xml.length()))));
            throw new RuntimeException("Failed to parse VMTEMPLATE_POOL XML", e);
        }
    }
	
	public static List<Integer> parseVrouterVmIds(String xml) {
		if (xml == null || xml.isBlank()) return new ArrayList<>();
		List<Integer> ids = new ArrayList<>();
		try {
			Document doc = parseXml(xml);
			XPath xpath = XPathFactory.newInstance().newXPath();
			NodeList nodes = (NodeList) xpath.evaluate("/VROUTER/VMS/ID", doc, XPathConstants.NODESET);
			for (int i = 0; i < nodes.getLength(); i++) {
				try {
					ids.add(Integer.parseInt(nodes.item(i).getTextContent().trim()));
				} catch (NumberFormatException ignored) {}
			}
		} catch (Exception e) {
			System.err.println("[OpenNebulaParser] VROUTER VM-ID extraction failed: "
					+ e.getClass().getSimpleName() + ": " + e.getMessage());
		}
		return ids;
	}

	private static Document parseXml(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(false);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setExpandEntityReferences(false);

        DocumentBuilder db = dbf.newDocumentBuilder();
        InputSource is = new InputSource(new StringReader(xml));
        return db.parse(is);
    }
	
	private static String evalString(XPath xpath, String expr, Node context, String def) throws XPathExpressionException {
        String s = xpath.evaluate(expr, context);
        if (s == null) return def;
        s = s.trim();
        return s.isEmpty() ? def : s;
    }

    private static int evalInt(XPath xpath, String expr, Node context, int def) throws XPathExpressionException {
        String s = evalString(xpath, expr, context, null);
        if (s == null) return def;
        try { return Integer.parseInt(s); } catch (NumberFormatException ignored) { return def; }
    }
	
}