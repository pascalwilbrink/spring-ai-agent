/*
 * Copyright 2023-present the original author or authors.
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

package org.springframework.ai.agent.agui.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.agui.community.core.event.JsonPatchOperation;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Computes the <a href="https://datatracker.ietf.org/doc/html/rfc6902">JSON patch</a>
 * between two JSON documents, made of {@code add}, {@code remove} and {@code replace}
 * operations: objects are compared member by member, while other values, arrays included,
 * are replaced as a whole when they differ.
 *
 * @author Pascal Wilbrink
 */
final class JsonPatches {

	private JsonPatches() {
	}

	/**
	 * Return the operations turning the given source into the given target, with values
	 * as maps, lists and scalar values.
	 * @param source the source document
	 * @param target the target document
	 * @param jsonMapper the mapper converting the values
	 * @return the operations, none if the documents are equal
	 */
	static List<JsonPatchOperation> diff(JsonNode source, JsonNode target, JsonMapper jsonMapper) {
		List<JsonPatchOperation> operations = new ArrayList<>();
		diff("", source, target, jsonMapper, operations);
		return operations;
	}

	private static void diff(String path, JsonNode source, JsonNode target, JsonMapper jsonMapper,
			List<JsonPatchOperation> operations) {
		if (source.equals(target)) {
			return;
		}
		if (!source.isObject() || !target.isObject()) {
			operations.add(new JsonPatchOperation("replace", path, value(target, jsonMapper)));
			return;
		}
		for (Map.Entry<String, JsonNode> member : source.properties()) {
			if (!target.has(member.getKey())) {
				operations.add(new JsonPatchOperation("remove", path + "/" + escape(member.getKey()), null));
			}
		}
		for (Map.Entry<String, JsonNode> member : target.properties()) {
			String memberPath = path + "/" + escape(member.getKey());
			JsonNode sourceMember = source.get(member.getKey());
			if (sourceMember == null) {
				operations.add(new JsonPatchOperation("add", memberPath, value(member.getValue(), jsonMapper)));
			}
			else {
				diff(memberPath, sourceMember, member.getValue(), jsonMapper, operations);
			}
		}
	}

	private static @Nullable Object value(JsonNode node, JsonMapper jsonMapper) {
		return jsonMapper.treeToValue(node, Object.class);
	}

	/**
	 * Escape a member name as a JSON pointer token.
	 */
	private static String escape(String name) {
		return name.replace("~", "~0").replace("/", "~1");
	}

}
