package com.rahman.opennebulashard.ui;

import java.util.List;
import java.util.stream.Collectors;

import org.opennebula.client.Client;
import org.opennebula.client.OneResponse;
import org.opennebula.client.Pool;
import org.opennebula.client.template.TemplatePool;

import com.rahman.arctic.shard.shards.ShardObjectType;
import com.rahman.arctic.shard.shards.ShardProviderUICreation;
import com.rahman.arctic.shard.shards.UIField;
import com.rahman.opennebulashard.objects.OpenNebulaProviderItem;
import com.rahman.opennebulashard.parser.OpenNebulaParser;
import com.rahman.opennebulashard.parser.objects.VMTemplateSummary;

public class GrabRouterTemplates extends ShardProviderUICreation<Client, List<OpenNebulaProviderItem>> {

	@UIField(key = "vrouter_template_id", label = "OpenNebula VRouter Template", object = ShardObjectType.ROUTER)
	public List<OpenNebulaProviderItem> returnResult(Client t) {
		OneResponse tp = TemplatePool.info(t, Pool.MINE);
		if (tp.isError()) {
			System.err.println("[GrabRouterTemplates] TemplatePool.info error: " + tp.getErrorMessage());
			return List.of();
		}
		List<VMTemplateSummary> templates = OpenNebulaParser.parseTemplatePoolXml(tp.getMessage());
		return templates.stream()
				.filter(e -> e.vrouter)
				.map(e -> new OpenNebulaProviderItem(String.valueOf(e.id), e.name + " (ID: " + e.id + ")"))
				.collect(Collectors.toList());
	}

}
