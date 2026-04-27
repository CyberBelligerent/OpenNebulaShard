package com.rahman.opennebulashard.ui;

import java.util.List;
import java.util.stream.Collectors;

import org.opennebula.client.Client;
import org.opennebula.client.OneResponse;
import org.opennebula.client.Pool;
import org.opennebula.client.vnet.VirtualNetworkPool;

import com.rahman.arctic.shard.shards.FieldType;
import com.rahman.arctic.shard.shards.ShardObjectType;
import com.rahman.arctic.shard.shards.ShardProviderUICreation;
import com.rahman.arctic.shard.shards.UIField;
import com.rahman.opennebulashard.objects.OpenNebulaProviderItem;
import com.rahman.opennebulashard.parser.OpenNebulaParser;
import com.rahman.opennebulashard.parser.objects.NetworkSummary;

public class GrabRouterNetworks extends ShardProviderUICreation<Client, List<OpenNebulaProviderItem>> {

	@UIField(key = "external_networks", label = "External OpenNebula Networks", object = ShardObjectType.ROUTER, type = FieldType.MULTI_SELECT)
	public List<OpenNebulaProviderItem> returnResult(Client t) {
		OneResponse network = VirtualNetworkPool.info(t, Pool.MINE);
		if (network.isError()) {
			System.err.println("[GrabRouterNetworks] VirtualNetworkPool.info error: " + network.getErrorMessage());
			return List.of();
		}
		List<NetworkSummary> networks = OpenNebulaParser.parseNetworkPoolXml(network.getMessage());
		return networks.stream()
				.map(e -> {
					String displayName = e.ip != null
							? e.name + " (ID: " + e.id + ", " + e.ip + ")"
							: e.name + " (ID: " + e.id + ")";
					return new OpenNebulaProviderItem(String.valueOf(e.id), displayName);
				})
				.collect(Collectors.toList());
	}
}
