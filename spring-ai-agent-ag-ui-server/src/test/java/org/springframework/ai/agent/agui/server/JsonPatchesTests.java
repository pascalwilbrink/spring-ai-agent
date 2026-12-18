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

import java.util.List;
import java.util.Map;

import com.agui.community.core.event.JsonPatchOperation;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link JsonPatches}.
 *
 * @author Pascal Wilbrink
 */
class JsonPatchesTests {

	private final JsonMapper jsonMapper = JsonMapper.shared();

	@Test
	void equalDocumentsHaveNoOperations() {
		assertThat(diff("{\"a\":[1,2],\"b\":{\"c\":true}}", "{\"b\":{\"c\":true},\"a\":[1,2]}")).isEmpty();
	}

	@Test
	void membersAreAddedRemovedAndReplaced() {
		assertThat(diff("{\"a\":1,\"b\":{\"c\":1,\"d\":2},\"e\":3}", "{\"a\":2,\"b\":{\"c\":1,\"f\":{\"g\":4}}}"))
			.containsExactly(new JsonPatchOperation("remove", "/e", null), new JsonPatchOperation("replace", "/a", 2),
					new JsonPatchOperation("remove", "/b/d", null),
					new JsonPatchOperation("add", "/b/f", Map.of("g", 4)));
	}

	@Test
	void arraysAndValuesOfAnotherTypeAreReplaced() {
		assertThat(diff("{\"a\":[1,2],\"b\":{\"c\":1}}", "{\"a\":[1,3],\"b\":\"text\"}")).containsExactly(
				new JsonPatchOperation("replace", "/a", List.of(1, 3)),
				new JsonPatchOperation("replace", "/b", "text"));
	}

	@Test
	void documentOfAnotherTypeIsReplaced() {
		assertThat(diff("{\"a\":1}", "[1]")).containsExactly(new JsonPatchOperation("replace", "", List.of(1)));
	}

	@Test
	void memberNamesAreEscaped() {
		assertThat(diff("{}", "{\"a/b~c\":null}")).containsExactly(new JsonPatchOperation("add", "/a~1b~0c", null));
	}

	private List<JsonPatchOperation> diff(String source, String target) {
		return JsonPatches.diff(read(source), read(target), this.jsonMapper);
	}

	private JsonNode read(String json) {
		return this.jsonMapper.readTree(json);
	}

}
