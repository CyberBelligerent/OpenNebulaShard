package com.rahman.opennebulashard;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.opennebula.client.Client;
import org.opennebula.client.ClientConfigurationException;
import org.opennebula.client.OneResponse;
import org.opennebula.client.image.Image;
import org.opennebula.client.secgroup.SecurityGroup;
import org.opennebula.client.template.Template;
import org.opennebula.client.template.TemplatePool;
import org.opennebula.client.vm.VirtualMachine;
import org.opennebula.client.vnet.VirtualNetwork;
import org.opennebula.client.vnet.VirtualNetworkPool;
import org.opennebula.client.vrouter.VirtualRouter;

import com.rahman.arctic.shard.ShardProviderTmpl;
import com.rahman.arctic.shard.ShardRunningContext;
import com.rahman.arctic.shard.configuration.ShardProfileSettingsReference;
import com.rahman.arctic.shard.objects.ArcticTask;
import com.rahman.arctic.shard.objects.abstraction.ArcticHostSO;
import com.rahman.arctic.shard.objects.abstraction.ArcticNetworkSO;
import com.rahman.arctic.shard.objects.abstraction.ArcticRouterSO;
import com.rahman.arctic.shard.objects.abstraction.ArcticSecurityGroupRuleSO;
import com.rahman.arctic.shard.objects.abstraction.ArcticSecurityGroupSO;
import com.rahman.arctic.shard.objects.abstraction.ArcticVolumeSO;
import com.rahman.opennebulashard.ui.GrabHostNetworks;
import com.rahman.opennebulashard.ui.GrabNetworkDriver;
import com.rahman.opennebulashard.ui.GrabRouterNetworks;
import com.rahman.opennebulashard.ui.GrabRouterTemplates;
import com.rahman.opennebulashard.ui.GrabVMTemplates;
import com.rahman.opennebulashard.ui.SetBridgeInterface;
import com.rahman.opennebulashard.ui.SetHostExternalNetworkIps;
import com.rahman.opennebulashard.ui.SetHostNetworkIps;
import com.rahman.opennebulashard.ui.SetNetworkContextVariables;
import com.rahman.opennebulashard.ui.SetPhysicalDevice;
import com.rahman.opennebulashard.ui.SetRouterContextVariables;
import com.rahman.opennebulashard.ui.SetRouterExternalNetworkIps;
import com.rahman.opennebulashard.ui.SetRouterNetworkIps;
import com.rahman.opennebulashard.ui.SetVMContextVariables;
import com.rahman.opennebulashard.ui.SetVlanId;

public class OpenNebulaShard extends ShardProviderTmpl<Client> {

	private volatile int imageDatastoreId = 1;

	@Override
	public String getDomain() {
		return "opennebula";
	}

	@Override
	public void pluginEnabled() {
		registerUICreation(new GrabRouterTemplates());
		registerUICreation(new GrabVMTemplates());
		registerUICreation(new GrabHostNetworks());
		registerUICreation(new GrabRouterNetworks());
		registerUICreation(new GrabNetworkDriver());
		registerUICreation(new SetVlanId());
		registerUICreation(new SetBridgeInterface());
		registerUICreation(new SetPhysicalDevice());
		registerUICreation(new SetVMContextVariables());
		registerUICreation(new SetRouterContextVariables());
		registerUICreation(new SetNetworkContextVariables());
		registerUICreation(new SetHostNetworkIps());
		registerUICreation(new SetRouterNetworkIps());
		registerUICreation(new SetHostExternalNetworkIps());
		registerUICreation(new SetRouterExternalNetworkIps());
	}

	@Override
	public Client createClient(ShardProfileSettingsReference config) {
		try {
			System.out.println("Attempting to Create OpenNebula Client...");

			String endpoint = config.getConfiguration("endpoint");
			String username = config.getConfiguration("username");
			String password = config.getConfiguration("password");

			String imageDs = config.getConfiguration("image_datastore_id");
			if (imageDs != null && !imageDs.isBlank()) {
				imageDatastoreId = Integer.parseInt(imageDs.trim());
			}

			System.out.println("Connecting User: " + config.getUsername());
			System.out.println("Connecting using the following settings:");
			System.out.println("\tEndpoint: " + endpoint);
			System.out.println("\tUsername: " + username);
			System.out.println("\tPassword: ********************");

			return new Client(username + ":" + password, endpoint);
		} catch (ClientConfigurationException e) {
			e.printStackTrace();
			return null;
		}
	}

	@Override
	protected ArcticTask<Client, VirtualMachine> buildHost(ShardRunningContext<Client> context, ArcticHostSO ah) {
		LinkedHashMap<String, ArcticTask<Client, VirtualNetwork>> networkTasks = new LinkedHashMap<>();
		List<ArcticTask<Client, ?>> depends = new ArrayList<>();

		System.out.println("[buildHost] '" + ah.getName() + "' networks=" + ah.getNetworks()
				+ "  contextKeys=" + context.getNetworkTasks().keySet());
		ah.getNetworks().forEach(netName -> {
			ArcticTask<Client, VirtualNetwork> netTask = getTypedTask(context.getNetworkTasks(), netName);
			System.out.println("[buildHost]   lookup '" + netName + "' → " + (netTask != null ? "FOUND" : "NULL"));
			if (netTask != null) {
				networkTasks.put(netName, netTask);
				depends.add(netTask);
			}
		});

		int priority = ah.getPriorityOverride() != null ? ah.getPriorityOverride() : 10;
		ArcticTask<Client, VirtualMachine> task = new ArcticTask<Client, VirtualMachine>(priority, context.getClient(),
				depends) {
			@Override
			public VirtualMachine action() {
				
				// Both name and ID check
				int templateId;
				String templateIdStr = ah.getExtraVariables().get("vm_template_id");
				if (templateIdStr != null && !templateIdStr.isBlank()) {
					templateId = Integer.parseInt(templateIdStr.trim());
				} else {
					String templateName = ah.getExtraVariables().get("vm_template_name");
					if (templateName == null || templateName.isBlank()) {
						System.err.println("No vm_template_id or vm_template_name in extraVariables for host: "
								+ ah.getName());
						return null;
					}
					Integer resolved = resolveTemplateIdByName(getClient(), templateName);
					if (resolved == null) {
						System.err.println("[buildHost] vm_template_name='" + templateName
								+ "' not found on hypervisor for host: " + ah.getName());
						return null;
					}
					templateId = resolved;
				}

				Map<String, String> ipOverrides = parseKeyValue(ah.getExtraVariables().get("network_ips"));
				Map<String, String> extIpOverrides = parseKeyValue(ah.getExtraVariables().get("external_network_ips"));

				StringBuilder nicTemplate = new StringBuilder();
				for (Map.Entry<String, ArcticTask<Client, VirtualNetwork>> entry : networkTasks.entrySet()) {
					String netName = entry.getKey();
					ArcticTask<Client, VirtualNetwork> netTask = entry.getValue();
					if (netTask != null && netTask.getResource() != null) {
						String resolvedNetId = netTask.getResource().getId();
						String ipOverride = ipOverrides.get(netName);
						System.out.println("[buildHost] NIC resolved — network resource id=" + resolvedNetId
								+ (ipOverride != null ? "  IP=" + ipOverride : ""));
						nicTemplate.append(buildNicEntry(resolvedNetId, ipOverride));
					} else {
						System.out.println("[buildHost] NIC skipped — netTask=" + netTask + "  resource="
								+ (netTask != null ? netTask.getResource() : "n/a"));
					}
				}

				// Append NICs for any non-ARCITC networks
				for (String extId : parseMultiSelect(ah.getExtraVariables().get("external_networks"))) {
					String ipOverride = extIpOverrides.get(extId);
					System.out.println("[buildHost] external NIC — network id=" + extId
							+ (ipOverride != null ? "  IP=" + ipOverride : ""));
					nicTemplate.append(buildNicEntry(extId, ipOverride));
				}

				// build ARCTIC specific networks
				String provNames = ah.getExtraVariables().get("provider_network_names");
				if (provNames != null && !provNames.isBlank()) {
					for (String rawName : provNames.split(",")) {
						String netName = rawName.trim();
						if (netName.isEmpty()) continue;
						Integer resolvedId = resolveNetworkIdByName(getClient(), netName);
						if (resolvedId == null) {
							System.out.println("[buildHost] provider_network '" + netName
									+ "' not found on hypervisor — skipping");
							continue;
						}
						System.out.println("[buildHost] provider_network NIC — name=" + netName
								+ " id=" + resolvedId);
						nicTemplate.append(buildNicEntry(String.valueOf(resolvedId), null));
					}
				}

				// Merge custom CONTEXT and Template CONTEXT from OpenNebula
				LinkedHashMap<String, String> ctxDefaults = new LinkedHashMap<>(
						readTemplateContext(getClient(), templateId));
				ctxDefaults.put("NETWORK", "YES");
				ctxDefaults.putIfAbsent("SSH_PUBLIC_KEY", "$USER[SSH_PUBLIC_KEY]");
				String ctxBlock = buildContextBlock(ah.getExtraVariables().get("context"), ctxDefaults);
				if (!ctxBlock.isEmpty()) nicTemplate.append(ctxBlock);

				System.out.println("[buildHost] '" + ah.getName() + "' extraTemplate=" + nicTemplate);
				OneResponse rc = Template.instantiate(getClient(), templateId, ah.getName(), false,
						nicTemplate.toString(), false);
				if (rc.isError()) {
					System.err.println("Failed to instantiate VM '" + ah.getName() + "': " + rc.getErrorMessage());
					return null;
				}

				int vmId = Integer.parseInt(rc.getMessage());
				VirtualMachine vm = new VirtualMachine(vmId, getClient());
				vm.info();
				return vm;
			}

			@Override
			public void waitMethod(VirtualMachine resource) {
				if (resource == null) return;
				try {
					for (int i = 0; i < 120; i++) {
						OneResponse info = resource.info();
						if (info.isError()) {
							System.err.println("[buildHost] waitMethod info error for '" + ah.getName() + "': "
									+ info.getErrorMessage());
							break;
						}
						int state = resource.state();
						if (state == 6 || state == 7) break;
						int lcm = resource.lcmState();
						if (state == 3 && lcm == 3) break;
						Thread.sleep(2000);
					}
					String ip = resource.xpath("TEMPLATE/NIC/IP");
					if (ip != null && !ip.isBlank()) {
						ah.setIp(ip);
						System.out.println("[buildHost] '" + ah.getName() + "' IP=" + ip);
					} else {
						System.out.println("[buildHost] '" + ah.getName() + "' no NIC IP found in VM XML");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				} catch (Exception e) {
					System.err.println("[buildHost] waitMethod error for '" + ah.getName() + "': " + e.getMessage());
				}
			}
		};

		task.setOnComplete(vm -> ah.setProviderId(String.valueOf(vm.getId())));
		return task;
	}

	@Override
	protected ArcticTask<Client, VirtualNetwork> buildNetwork(ShardRunningContext<Client> context, ArcticNetworkSO an) {
		ArcticTask<Client, VirtualNetwork> task = new ArcticTask<Client, VirtualNetwork>(0, context.getClient()) {
			@Override
			public VirtualNetwork action() {
				String vnMad = an.getExtraVariables().getOrDefault("vn_mad", "bridge");
				String bridge = an.getExtraVariables().getOrDefault("bridge", "br0");
				String vlanId = an.getExtraVariables().get("vlan_id");
				String phydev = an.getExtraVariables().get("phydev");

				String cidr = normaliseCidr(an.getIpCidr(), an.getIpGateway());
				String startIp = an.getIpRangeStart() != null ? an.getIpRangeStart() : deriveStartFromCidr(cidr);
				int size = (an.getIpRangeStart() != null && an.getIpRangeEnd() != null)
						? addressRangeSize(an.getIpRangeStart(), an.getIpRangeEnd())
						: sizeFromCidr(cidr);
				String mask = cidrToNetmask(cidr);

				StringBuilder driverSb = new StringBuilder();
				if (bridge != null && !bridge.isBlank())
					driverSb.append("<BRIDGE>").append(bridge).append("</BRIDGE>");
				if ("vxlan".equalsIgnoreCase(vnMad) || "ovswitch".equalsIgnoreCase(vnMad)) {
					if (phydev != null && !phydev.isBlank())
						driverSb.append("<PHYDEV>").append(phydev).append("</PHYDEV>");
					if (vlanId != null && !vlanId.isBlank())
						driverSb.append("<VLAN_ID>").append(vlanId).append("</VLAN_ID>");
				}
				String driverXml = driverSb.toString();

				String template = "<VNET>"
						+ "<NAME>" + an.getName() + "</NAME>"
						+ "<VN_MAD>" + vnMad + "</VN_MAD>"
						+ driverXml
						+ "<AR>"
							+ "<TYPE>IP4</TYPE>"
							+ "<IP>" + startIp + "</IP>"
							+ "<SIZE>" + size + "</SIZE>"
						+ "</AR>"
						+ "<GATEWAY>" + nvl(an.getIpGateway()) + "</GATEWAY>"
						+ "<NETWORK_MASK>" + mask + "</NETWORK_MASK>"
						+ buildNetworkExtraXml(an.getExtraVariables().get("context"))
						+ "</VNET>";

				OneResponse rc = VirtualNetwork.allocate(getClient(), template);
				if (rc.isError()) {
					System.err.println(
							"Failed to create VirtualNetwork '" + an.getName() + "': " + rc.getErrorMessage());
					return null;
				}

				int netId = Integer.parseInt(rc.getMessage());
				VirtualNetwork vn = new VirtualNetwork(netId, getClient());
				vn.info();
				System.out.println("[buildNetwork] '" + an.getName() + "' allocated — rc.getMessage()=" + netId
						+ "  vn.getId()=" + vn.getId());
				return vn;
			}

			@Override
			public void waitMethod(VirtualNetwork resource) {
				System.out.println("[buildNetwork] waitMethod — resource="
						+ (resource != null ? "id=" + resource.getId() : "null"));
			}
		};

		task.setOnComplete(vn -> {
			System.out.println("[buildNetwork] onComplete — vn.getId()=" + vn.getId());
			an.setProviderId(String.valueOf(vn.getId()));
		});
		return task;
	}

	@Override
	protected ArcticTask<Client, SecurityGroup> buildSecurityGroup(ShardRunningContext<Client> context,
			ArcticSecurityGroupSO asg) {
		ArcticTask<Client, SecurityGroup> task = new ArcticTask<Client, SecurityGroup>(4, context.getClient()) {
			@Override
			public SecurityGroup action() {
				String template = "<SECURITY_GROUP>"
						+ "<NAME>" + asg.getName() + "</NAME>"
						+ "<DESCRIPTION>" + nvl(asg.getDescription()) + "</DESCRIPTION>"
						+ "</SECURITY_GROUP>";

				OneResponse rc = SecurityGroup.allocate(getClient(), template);
				if (rc.isError()) {
					System.err.println(
							"Failed to create SecurityGroup '" + asg.getName() + "': " + rc.getErrorMessage());
					return null;
				}

				int sgId = Integer.parseInt(rc.getMessage());
				return new SecurityGroup(sgId, getClient());
			}

			@Override
			public void waitMethod(SecurityGroup resource) {
			}
		};

		task.setOnComplete(sg -> asg.setProviderId(String.valueOf(sg.getId())));
		return task;
	}

	@Override
	protected ArcticTask<Client, Void> buildSecurityGroupRule(ShardRunningContext<Client> context,
			ArcticSecurityGroupRuleSO asgr) {
		ArcticTask<Client, SecurityGroup> sgTask = getTypedTask(context.getSecurityGroupTasks(), asgr.getSecGroup());

		return new ArcticTask<Client, Void>(5, context.getClient(), List.of(sgTask)) {
			@Override
			public Void action() {
				SecurityGroup sg = sgTask.getResource();
				if (sg == null) {
					System.err.println("Parent security group not found for rule: " + asgr.getName());
					return null;
				}

				// OpenNebula uses inbound/outbound; ARCTIC uses ingress/egress
				String ruleType = "egress".equalsIgnoreCase(asgr.getDirection()) ? "outbound" : "inbound";
				String protocol = asgr.getProtocol() != null ? asgr.getProtocol().toUpperCase() : "ALL";
				String range = asgr.getStartPortRange() + ":" + asgr.getEndPortRange();

				String ruleTemplate = "RULE = ["
						+ "PROTOCOL = \"" + protocol + "\", "
						+ "RULE_TYPE = \"" + ruleType + "\", "
						+ "RANGE = \"" + range + "\""
						+ "]";

				OneResponse rc = sg.update(ruleTemplate, false);
				if (rc.isError()) {
					System.err.println("Failed to add rule to SecurityGroup '" + asgr.getSecGroup() + "': "
							+ rc.getErrorMessage());
				}
				return null;
			}

			@Override
			public void waitMethod(Void resource) {
			}
		};
	}

	@Override
	protected ArcticTask<Client, VirtualRouter> buildRouter(ShardRunningContext<Client> context, ArcticRouterSO ar) {
		LinkedHashMap<String, ArcticTask<Client, VirtualNetwork>> networkTasks = new LinkedHashMap<>();
		List<ArcticTask<Client, ?>> depends = new ArrayList<>();

		ar.getConnectedNetworkNames().forEach(netName -> {
			ArcticTask<Client, VirtualNetwork> netTask = getTypedTask(context.getNetworkTasks(), netName);
			if (netTask != null) {
				networkTasks.put(netName, netTask);
				depends.add(netTask);
			}
		});

		ArcticTask<Client, VirtualRouter> task = new ArcticTask<Client, VirtualRouter>(1, context.getClient(),
				depends) {
			@Override
			public VirtualRouter action() {
				String vrTplIdStr = ar.getExtraVariables().get("vrouter_template_id");
				if (vrTplIdStr == null || vrTplIdStr.isBlank()) {
					System.err.println("No vrouter_template_id in extraVariables for router: " + ar.getName());
					return null;
				}
				int vrouterTemplateId = Integer.parseInt(vrTplIdStr.trim());

				String vrTemplate = "<VROUTER><NAME>" + ar.getName() + "</NAME></VROUTER>";
				OneResponse allocRc = VirtualRouter.allocate(getClient(), vrTemplate);
				if (allocRc.isError()) {
					System.err.println(
							"Failed to allocate VirtualRouter '" + ar.getName() + "': " + allocRc.getErrorMessage());
					return null;
				}

				int vrId = Integer.parseInt(allocRc.getMessage());
				VirtualRouter vr = new VirtualRouter(vrId, getClient());

				Map<String, String> ipOverrides = parseKeyValue(ar.getExtraVariables().get("network_ips"));
				Map<String, String> extIpOverrides = parseKeyValue(ar.getExtraVariables().get("external_network_ips"));

				for (Map.Entry<String, ArcticTask<Client, VirtualNetwork>> entry : networkTasks.entrySet()) {
					String netName = entry.getKey();
					ArcticTask<Client, VirtualNetwork> netTask = entry.getValue();
					if (netTask == null || netTask.getResource() == null) continue;
					String netId = netTask.getResource().getId();
					String ipOverride = ipOverrides.get(netName);
					String nicEntry = buildNicEntry(netId, ipOverride).trim();
					OneResponse nicRc = vr.nicAttach(nicEntry);
					if (nicRc.isError()) {
						System.err.println("[buildRouter] Failed to attach NIC (network=" + netId
								+ ") to VRouter '" + ar.getName() + "': " + nicRc.getErrorMessage());
					} else {
						System.out.println("[buildRouter] Attached NIC network=" + netId
								+ (ipOverride != null ? " IP=" + ipOverride : "")
								+ " to VRouter '" + ar.getName() + "'");
					}
				}

				for (String extId : parseMultiSelect(ar.getExtraVariables().get("external_networks"))) {
					String ipOverride = extIpOverrides.get(extId);
					String nicEntry = buildNicEntry(extId, ipOverride).trim();
					OneResponse nicRc = vr.nicAttach(nicEntry);
					if (nicRc.isError()) {
						System.err.println("[buildRouter] Failed to attach external NIC (network=" + extId
								+ ") to VRouter '" + ar.getName() + "': " + nicRc.getErrorMessage());
					} else {
						System.out.println("[buildRouter] Attached external NIC network=" + extId
								+ (ipOverride != null ? " IP=" + ipOverride : "")
								+ " to VRouter '" + ar.getName() + "'");
					}
				}

				LinkedHashMap<String, String> vrCtxDefaults = new LinkedHashMap<>(
						readTemplateContext(getClient(), vrouterTemplateId));
				vrCtxDefaults.put("NETWORK", "YES");
				vrCtxDefaults.putIfAbsent("SSH_PUBLIC_KEY", "$USER[SSH_PUBLIC_KEY]");
				String vrCtxBlock = buildContextBlock(ar.getExtraVariables().get("context"), vrCtxDefaults);
				OneResponse instRc = vr.instantiate(1, vrouterTemplateId, ar.getName(), false, vrCtxBlock);
				if (instRc.isError()) {
					System.err.println("Failed to instantiate VirtualRouter '" + ar.getName() + "': "
							+ instRc.getErrorMessage());
				}

				return vr;
			}

			@Override
			public void waitMethod(VirtualRouter resource) {
			}
		};

		task.setOnComplete(vr -> ar.setProviderId(String.valueOf(vr.getId())));
		return task;
	}

	@Override
	protected ArcticTask<Client, Image> buildVolume(ShardRunningContext<Client> context, ArcticVolumeSO av) {
		ArcticTask<Client, Image> task = new ArcticTask<Client, Image>(2, context.getClient()) {
			@Override
			public Image action() {
				if (av.isBootable() && av.getImageId() != null && !av.getImageId().isBlank()) {
					Image source = new Image(Integer.parseInt(av.getImageId().trim()), getClient());
					OneResponse rc = source.clone(av.getName());
					if (rc.isError()) {
						System.err.println("Failed to clone Image '" + av.getName() + "': " + rc.getErrorMessage());
						return null;
					}
					return new Image(Integer.parseInt(rc.getMessage()), getClient());
				}

				String template = "<IMAGE>"
						+ "<NAME>" + av.getName() + "</NAME>"
						+ "<TYPE>DATABLOCK</TYPE>"
						+ "<SIZE>" + av.getSize() + "</SIZE>"
						+ "<DESCRIPTION>" + nvl(av.getDescription()) + "</DESCRIPTION>"
						+ "<FORMAT>raw</FORMAT>"
						+ "<PERSISTENT>YES</PERSISTENT>"
						+ "</IMAGE>";

				OneResponse rc = Image.allocate(getClient(), template, imageDatastoreId);
				if (rc.isError()) {
					System.err.println("Failed to create Image '" + av.getName() + "': " + rc.getErrorMessage());
					return null;
				}

				return new Image(Integer.parseInt(rc.getMessage()), getClient());
			}

			@Override
			public void waitMethod(Image resource) {
			}
		};

		task.setOnComplete(img -> av.setProviderId(String.valueOf(img.getId())));
		return task;
	}

	@Override
	protected boolean templateExists(ShardRunningContext<Client> context, String name) {
		if (name == null || name.isBlank()) return false;
		try {
			TemplatePool pool = new TemplatePool(context.getClient());
			OneResponse rc = pool.info();
			if (rc.isError()) {
				System.err.println("[templateExists] pool.info error: " + rc.getErrorMessage());
				return false;
			}
			for (Template t : pool) {
				if (name.equals(t.getName())) return true;
			}
			return false;
		} catch (Exception e) {
			e.printStackTrace();
			return false;
		}
	}

	private LinkedHashMap<String, String> readTemplateContext(Client client, int templateId) {
		LinkedHashMap<String, String> out = new LinkedHashMap<>();
		if (templateId < 0) return out;
		try {
			Template t = new Template(templateId, client);
			OneResponse rc = t.info();
			if (rc.isError()) {
				System.err.println("[readTemplateContext] info error for template " + templateId
						+ ": " + rc.getErrorMessage());
				return out;
			}
			javax.xml.parsers.DocumentBuilderFactory dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance();
			dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			org.w3c.dom.Document doc = dbf.newDocumentBuilder().parse(
					new java.io.ByteArrayInputStream(
							rc.getMessage().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
			org.w3c.dom.NodeList ctxNodes = doc.getElementsByTagName("CONTEXT");
			if (ctxNodes.getLength() == 0) return out;
			org.w3c.dom.NodeList children = ctxNodes.item(0).getChildNodes();
			for (int i = 0; i < children.getLength(); i++) {
				org.w3c.dom.Node n = children.item(i);
				if (n.getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) continue;
				out.put(n.getNodeName(), n.getTextContent() == null ? "" : n.getTextContent());
			}
		} catch (Exception e) {
			System.err.println("[readTemplateContext] parse error for template " + templateId
					+ ": " + e.getMessage());
		}
		return out;
	}

	private Integer resolveNetworkIdByName(Client client, String name) {
		if (name == null || name.isBlank()) return null;
		try {
			VirtualNetworkPool pool = new VirtualNetworkPool(client);
			OneResponse rc = pool.info();
			if (rc.isError()) {
				System.err.println("[resolveNetworkIdByName] pool.info error: " + rc.getErrorMessage());
				return null;
			}
			for (VirtualNetwork vn : pool) {
				if (name.equals(vn.getName())) return Integer.parseInt(vn.getId());
			}
			return null;
		} catch (Exception e) {
			e.printStackTrace();
			return null;
		}
	}

	private Integer resolveTemplateIdByName(Client client, String name) {
		if (name == null || name.isBlank()) return null;
		try {
			TemplatePool pool = new TemplatePool(client);
			OneResponse rc = pool.info();
			if (rc.isError()) {
				System.err.println("[resolveTemplateIdByName] pool.info error: " + rc.getErrorMessage());
				return null;
			}
			for (Template t : pool) {
				if (name.equals(t.getName())) return Integer.parseInt(t.getId());
			}
			return null;
		} catch (Exception e) {
			e.printStackTrace();
			return null;
		}
	}

	@Override
	protected String uploadTemplate(ShardRunningContext<Client> context, Path filePath, String name) {
		if (filePath == null || !Files.exists(filePath)) {
			System.err.println("[uploadTemplate] file not found: " + filePath);
			return null;
		}
		if (name == null || name.isBlank()) {
			System.err.println("[uploadTemplate] name is blank");
			return null;
		}

		Client client = context.getClient();

		String lower = filePath.getFileName().toString().toLowerCase();
		boolean isIso = lower.endsWith(".iso");
		String imgType = isIso ? "CDROM" : "OS";
		String imgFormat = isIso ? "raw" : "qcow2";

		String imageXml = "<IMAGE>"
				+ "<NAME>" + name + "</NAME>"
				+ "<TYPE>" + imgType + "</TYPE>"
				+ "<PATH>" + filePath.toAbsolutePath() + "</PATH>"
				+ "<FORMAT>" + imgFormat + "</FORMAT>"
				+ "<PERSISTENT>NO</PERSISTENT>"
				+ "</IMAGE>";

		OneResponse imgRc = Image.allocate(client, imageXml, imageDatastoreId);
		if (imgRc.isError()) {
			System.err.println("[uploadTemplate] image allocate error: " + imgRc.getErrorMessage());
			return null;
		}
		int imageId = Integer.parseInt(imgRc.getMessage());
		System.out.println("[uploadTemplate] image '" + name + "' allocated id=" + imageId);

		Image img = new Image(imageId, client);
		try {
			for (int i = 0; i < 180; i++) {
				OneResponse info = img.info();
				if (info.isError()) {
					System.err.println("[uploadTemplate] image info error: " + info.getErrorMessage());
					return null;
				}
				int state = img.state();
				if (state == 1) break;
				if (state == 5) {
					System.err.println("[uploadTemplate] image '" + name + "' entered ERROR state");
					return null;
				}
				Thread.sleep(2000);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		}

		StringBuilder vmTpl = new StringBuilder();
		vmTpl.append("NAME = \"").append(name).append("\"\n");
		vmTpl.append("CPU = 1\n");
		vmTpl.append("VCPU = 1\n");
		vmTpl.append("MEMORY = 512\n");
		if (isIso) {
			vmTpl.append("DISK = [ IMAGE_ID = ").append(imageId).append(" ]\n");
			vmTpl.append("OS = [ BOOT = \"cdrom\" ]\n");
		} else {
			vmTpl.append("DISK = [ IMAGE_ID = ").append(imageId).append(" ]\n");
			vmTpl.append("OS = [ BOOT = \"disk0\" ]\n");
		}
		vmTpl.append("GRAPHICS = [ TYPE = \"vnc\", LISTEN = \"0.0.0.0\" ]\n");

		OneResponse tplRc = Template.allocate(client, vmTpl.toString());
		if (tplRc.isError()) {
			System.err.println("[uploadTemplate] template allocate error: " + tplRc.getErrorMessage());
			return null;
		}
		String tplId = tplRc.getMessage();
		System.out.println("[uploadTemplate] template '" + name + "' registered id=" + tplId);
		return tplId;
	}

	@Override
	protected ArcticTask<Client, ?> destroyHost(ShardRunningContext<Client> context, ArcticHostSO ah) {
		int priority = ah.getDestroyPriorityOverride() != null ? ah.getDestroyPriorityOverride() : 4;
		return new ArcticTask<Client, Void>(priority, context.getClient()) {
			@Override
			public Void action() {
				VirtualMachine vm = new VirtualMachine(Integer.parseInt(ah.getProviderId()), getClient());
				OneResponse rc = vm.terminate(true);
				if (rc.isError()) {
					System.err.println("Failed to terminate VM '" + ah.getName() + "': " + rc.getErrorMessage());
				}
				return null;
			}

			@Override
			public void waitMethod(Void resource) {
				try {
					VirtualMachine vm = new VirtualMachine(Integer.parseInt(ah.getProviderId()), getClient());
					for (int i = 0; i < 120; i++) {
						OneResponse info = vm.info();
						if (info.isError()) break;
						if (vm.state() == 6) break;
						Thread.sleep(2000);
					}
					System.out.println("[destroyHost] '" + ah.getName() + "' reached DONE / not found — proceeding");
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				} catch (Exception e) {
					System.err.println("[destroyHost] waitMethod error for '" + ah.getName() + "': " + e.getMessage());
				}
			}
		};
	}

	@Override
	protected ArcticTask<Client, ?> destroyNetwork(ShardRunningContext<Client> context, ArcticNetworkSO an) {
		List<ArcticTask<Client, ?>> depends = new ArrayList<>(context.getDestroyInstanceTasks().values());
		depends.addAll(context.getDestroyRouterTasks().values());

		return new ArcticTask<Client, Void>(0, context.getClient(), depends) {
			@Override
			public Void action() {
				VirtualNetwork vn = new VirtualNetwork(Integer.parseInt(an.getProviderId()), getClient());
				OneResponse rc = vn.delete();
				if (rc.isError()) {
					System.err.println(
							"Failed to delete VirtualNetwork '" + an.getName() + "': " + rc.getErrorMessage());
				}
				return null;
			}

			@Override
			public void waitMethod(Void resource) {
			}
		};
	}

	@Override
	protected ArcticTask<Client, ?> destroySecurityGroup(ShardRunningContext<Client> context,
			ArcticSecurityGroupSO asg) {
		return new ArcticTask<Client, Void>(3, context.getClient()) {
			@Override
			public Void action() {
				SecurityGroup sg = new SecurityGroup(Integer.parseInt(asg.getProviderId()), getClient());
				OneResponse rc = sg.delete();
				if (rc.isError()) {
					System.err.println(
							"Failed to delete SecurityGroup '" + asg.getName() + "': " + rc.getErrorMessage());
				}
				return null;
			}

			@Override
			public void waitMethod(Void resource) {
			}
		};
	}

	@Override
	protected ArcticTask<Client, ?> destroySecurityGroupRule(ShardRunningContext<Client> context,
			ArcticSecurityGroupRuleSO asgr) {
		return new ArcticTask<Client, Void>(2, context.getClient()) {
			@Override
			public Void action() {
				return null;
			}

			@Override
			public void waitMethod(Void resource) {
			}
		};
	}

	@Override
	protected ArcticTask<Client, ?> destroyRouter(ShardRunningContext<Client> context, ArcticRouterSO ar) {
		return new ArcticTask<Client, Void>(1, context.getClient()) {
			private final List<Integer> vmIds = new ArrayList<>();

			@Override
			public Void action() {
				VirtualRouter vr = new VirtualRouter(Integer.parseInt(ar.getProviderId()), getClient());
				OneResponse infoRc = vr.info();
				if (!infoRc.isError()) {
					vmIds.addAll(com.rahman.opennebulashard.parser.OpenNebulaParser
							.parseVrouterVmIds(infoRc.getMessage()));
				}
				System.out.println("[destroyRouter] '" + ar.getName() + "' vmIds=" + vmIds);
				OneResponse rc = vr.delete();
				if (rc.isError()) {
					System.err.println(
							"Failed to delete VirtualRouter '" + ar.getName() + "': " + rc.getErrorMessage());
				}
				return null;
			}

			@Override
			public void waitMethod(Void resource) {
				try {
					for (Integer vmId : vmIds) {
						VirtualMachine vm = new VirtualMachine(vmId, getClient());
						for (int i = 0; i < 120; i++) {
							OneResponse inf = vm.info();
							if (inf.isError()) break;
							if (vm.state() == 6) break;
							Thread.sleep(2000);
						}
					}
					System.out.println("[destroyRouter] '" + ar.getName() + "' VMs drained");
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				} catch (Exception e) {
					System.err.println("[destroyRouter] waitMethod error for '" + ar.getName() + "': "
							+ e.getMessage());
				}
			}
		};
	}

	@Override
	protected ArcticTask<Client, ?> destroyVolume(ShardRunningContext<Client> context, ArcticVolumeSO av) {
		return new ArcticTask<Client, Void>(5, context.getClient()) {
			@Override
			public Void action() {
				Image img = new Image(Integer.parseInt(av.getProviderId()), getClient());
				OneResponse rc = img.delete();
				if (rc.isError()) {
					System.err.println("Failed to delete Image '" + av.getName() + "': " + rc.getErrorMessage());
				}
				return null;
			}

			@Override
			public void waitMethod(Void resource) {
			}
		};
	}

	private int addressRangeSize(String startIp, String endIp) {
		return (int) (ipToLong(endIp) - ipToLong(startIp) + 1);
	}

	private long ipToLong(String ip) {
		String[] parts = ip.split("\\.");
		long v = 0;
		for (String p : parts)
			v = v * 256 + Long.parseLong(p);
		return v;
	}

	private String normaliseCidr(String cidr, String gateway) {
		if (cidr == null || cidr.isBlank())
			return "0.0.0.0/0";
		if (cidr.contains("/"))
			return cidr;
		int prefix = Integer.parseInt(cidr.trim());
		if (gateway != null && !gateway.isBlank()) {
			int maskBits = prefix == 0 ? 0 : (0xffffffff << (32 - prefix));
			long network = ipToLong(gateway) & (maskBits & 0xFFFFFFFFL);
			return longToIp(network) + "/" + prefix;
		}
		return "0.0.0.0/" + prefix;
	}

	private String cidrToNetmask(String cidr) {
		if (cidr == null || !cidr.contains("/"))
			return "255.255.255.0";
		int prefix = Integer.parseInt(cidr.split("/")[1]);
		if (prefix == 0)
			return "0.0.0.0";
		int mask = 0xffffffff << (32 - prefix);
		return ((mask >>> 24) & 0xff) + "." + ((mask >>> 16) & 0xff) + "." + ((mask >>> 8) & 0xff) + "."
				+ (mask & 0xff);
	}

	private String deriveStartFromCidr(String cidr) {
		if (cidr == null || !cidr.contains("/"))
			return "0.0.0.0";
		String network = cidr.split("/")[0];
		long addr = ipToLong(network) + 1;
		return longToIp(addr);
	}

	private int sizeFromCidr(String cidr) {
		if (cidr == null || !cidr.contains("/"))
			return 254;
		int prefix = Integer.parseInt(cidr.split("/")[1]);
		int total = 1 << (32 - prefix);
		return Math.max(1, total - 2);
	}

	private String longToIp(long addr) {
		return ((addr >> 24) & 0xff) + "." + ((addr >> 16) & 0xff) + "." + ((addr >> 8) & 0xff) + "."
				+ (addr & 0xff);
	}

	private String nvl(String s) {
		return s != null ? s : "";
	}

	private String buildNicEntry(String networkId, String ip) {
		StringBuilder sb = new StringBuilder("NIC = [ NETWORK_ID = \"").append(networkId).append("\"");
		if (ip != null && !ip.isBlank()) {
			sb.append(", IP = \"").append(ip.trim()).append("\"");
		}
		sb.append(" ]\n");
		return sb.toString();
	}

	private Map<String, String> parseKeyValue(String raw) {
		if (raw == null || raw.isBlank()) return Map.of();
		Map<String, String> out = new HashMap<>();
		for (String line : raw.split("\n")) {
			line = line.trim();
			if (line.isEmpty()) continue;
			int eq = line.indexOf('=');
			if (eq <= 0) continue;
			String key = line.substring(0, eq).trim();
			String value = line.substring(eq + 1).trim();
			if (!key.isEmpty()) out.put(key, value);
		}
		return out;
	}

	private List<String> parseMultiSelect(String raw) {
		if (raw == null || raw.isBlank()) return List.of();
		String trimmed = raw.trim();
		if (trimmed.startsWith("[")) trimmed = trimmed.substring(1);
		if (trimmed.endsWith("]")) trimmed = trimmed.substring(0, trimmed.length() - 1);
		List<String> out = new ArrayList<>();
		for (String piece : trimmed.split(",")) {
			String v = piece.trim();
			if (v.startsWith("'") || v.startsWith("\"")) v = v.substring(1);
			if (v.endsWith("'") || v.endsWith("\"")) v = v.substring(0, v.length() - 1);
			v = v.trim();
			if (!v.isEmpty()) out.add(v);
		}
		return out;
	}

	private String buildContextBlock(String contextStr, Map<String, String> defaults) {
		LinkedHashMap<String, String> merged = new LinkedHashMap<>(defaults);
		merged.putAll(parseKeyValue(contextStr));
		if (merged.isEmpty()) return "";
		StringBuilder sb = new StringBuilder("CONTEXT = [\n");
		int i = 0;
		for (Map.Entry<String, String> e : merged.entrySet()) {
			sb.append("  ").append(e.getKey()).append(" = \"").append(e.getValue()).append("\"");
			if (++i < merged.size()) sb.append(",");
			sb.append("\n");
		}
		sb.append("]\n");
		return sb.toString();
	}

	private String buildNetworkExtraXml(String contextStr) {
		if (contextStr == null || contextStr.isBlank()) return "";
		StringBuilder sb = new StringBuilder();
		for (String line : contextStr.split("\n")) {
			line = line.trim();
			if (line.isEmpty()) continue;
			int eq = line.indexOf('=');
			if (eq <= 0) continue;
			String key = line.substring(0, eq).trim().toUpperCase();
			String value = line.substring(eq + 1).trim();
			if (key.isEmpty()) continue;
			sb.append("<").append(key).append(">").append(value).append("</").append(key).append(">");
		}
		return sb.toString();
	}
}
