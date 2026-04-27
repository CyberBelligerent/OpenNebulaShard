package com.rahman.opennebulashard.ui;

import java.util.Map;

import org.opennebula.client.Client;

import com.rahman.arctic.shard.shards.FieldType;
import com.rahman.arctic.shard.shards.ShardObjectType;
import com.rahman.arctic.shard.shards.ShardProviderUICreation;
import com.rahman.arctic.shard.shards.UIField;

public class SetNetworkContextVariables extends ShardProviderUICreation<Client, Map<String, String>> {

	@UIField(key = "context", label = "Context", object = ShardObjectType.NETWORK, type = FieldType.KEY_VALUE)
	public Map<String, String> returnResult(Client t) {
		return null;
	}
}
