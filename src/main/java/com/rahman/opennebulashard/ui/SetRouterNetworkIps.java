package com.rahman.opennebulashard.ui;

import java.util.Map;

import org.opennebula.client.Client;

import com.rahman.arctic.shard.shards.FieldType;
import com.rahman.arctic.shard.shards.ShardObjectType;
import com.rahman.arctic.shard.shards.ShardProviderUICreation;
import com.rahman.arctic.shard.shards.UIField;

public class SetRouterNetworkIps extends ShardProviderUICreation<Client, Map<String, String>> {

	@UIField(key = "network_ips", label = "Per-NIC IP Override (ARCTIC networks)",
			object = ShardObjectType.ROUTER, type = FieldType.KEY_VALUE,
			keySource = "networks")
	public Map<String, String> returnResult(Client t) {
		return null;
	}
}
