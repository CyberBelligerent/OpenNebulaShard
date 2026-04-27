package com.rahman.opennebulashard.ui;

import java.util.List;

import org.opennebula.client.Client;

import com.rahman.arctic.shard.shards.FieldType;
import com.rahman.arctic.shard.shards.ShardObjectType;
import com.rahman.arctic.shard.shards.ShardProviderUICreation;
import com.rahman.arctic.shard.shards.UIField;
import com.rahman.opennebulashard.objects.OpenNebulaProviderItem;

public class GrabNetworkDriver extends ShardProviderUICreation<Client, List<OpenNebulaProviderItem>> {

	@UIField(key = "vn_mad", label = "Network Driver", object = ShardObjectType.NETWORK, type = FieldType.SELECT)
	public List<OpenNebulaProviderItem> returnResult(Client t) {
		return List.of(
			new OpenNebulaProviderItem("bridge",   "Bridge"),
			new OpenNebulaProviderItem("vxlan",    "VXLAN"),
			new OpenNebulaProviderItem("ovswitch", "OpenVSwitch")
		);
	}
}
