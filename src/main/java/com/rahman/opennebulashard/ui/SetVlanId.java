package com.rahman.opennebulashard.ui;

import org.opennebula.client.Client;

import com.rahman.arctic.shard.shards.FieldType;
import com.rahman.arctic.shard.shards.ShardObjectType;
import com.rahman.arctic.shard.shards.ShardProviderUICreation;
import com.rahman.arctic.shard.shards.UIField;

public class SetVlanId extends ShardProviderUICreation<Client, String> {

	@UIField(key = "vlan_id", label = "VLAN ID", object = ShardObjectType.NETWORK, type = FieldType.TEXT)
	public String returnResult(Client t) {
		return null;
	}
}
