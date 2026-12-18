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

import com.agui.community.core.agent.Context;
import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.JsonPatchOperation;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.StateDeltaEvent;
import com.agui.community.core.event.TextMessageStartEvent;
import com.agui.community.core.interrupt.Interrupt;
import com.agui.community.core.interrupt.InterruptOutcome;
import com.agui.community.core.interrupt.Resume;
import com.agui.community.core.interrupt.ResumeStatus;
import com.agui.community.core.interrupt.SuccessOutcome;
import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.FunctionCall;
import com.agui.community.core.message.Role;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;
import com.agui.community.core.message.UserMessage;
import com.agui.community.core.serialization.SerializationException;
import com.agui.community.core.tool.Tool;
import com.agui.community.core.tool.ToolParameters;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class JacksonAgUiSerializerTests {

	private final JacksonAgUiSerializer serializer = new JacksonAgUiSerializer();

	@Test
	void eventsHaveTheirTypeAndNoNullMembers() {
		String json = this.serializer.serialize(new TextMessageStartEvent("m1", Role.ASSISTANT));

		assertThat(json).isEqualTo("{\"type\":\"TEXT_MESSAGE_START\",\"messageId\":\"m1\",\"role\":\"assistant\"}");
	}

	@Test
	void eventsRoundTrip() {
		RunFinishedEvent event = new RunFinishedEvent("thread", "run", new SuccessOutcome(), Map.of("answer", 42), null,
				null);

		String json = this.serializer.serialize(event);

		assertThat(json).contains("\"outcome\":{\"type\":\"success\"}");
		assertThat(this.serializer.deserialize(json, Event.class)).isEqualTo(event);
	}

	@Test
	void interruptOutcomeRoundTrips() {
		RunFinishedEvent event = new RunFinishedEvent("thread", "run",
				new InterruptOutcome(List.of(new Interrupt("run#t.Y2FsbC0x", "tool_call", null, "call-1", null, null,
						Map.of("toolName", "confirm", "arguments", "{}")))),
				null, null, null);

		String json = this.serializer.serialize(event);

		assertThat(json).contains("\"outcome\":{\"type\":\"interrupt\",\"interrupts\":[{\"id\":\"run#t.Y2FsbC0x\","
				+ "\"reason\":\"tool_call\",\"toolCallId\":\"call-1\"");
		assertThat(this.serializer.deserialize(json, Event.class)).isEqualTo(event);
	}

	@Test
	void requiredPatchValuesAreKeptEvenIfNull() {
		String json = this.serializer.serialize(new StateDeltaEvent(List
			.of(new JsonPatchOperation("replace", "/city", null), new JsonPatchOperation("remove", "/date", null))));

		assertThat(json).contains("{\"op\":\"replace\",\"path\":\"/city\",\"value\":null}")
			.contains("{\"op\":\"remove\",\"path\":\"/date\"}");
	}

	@Test
	void messagesHaveTheirRoleAndToolCallsTheirType() {
		String json = this.serializer.serialize(new AssistantMessage("2", null, null,
				List.of(new ToolCall("call-1", new FunctionCall("weather", "{}")))));

		assertThat(json).contains("\"role\":\"assistant\"")
			.contains(
					"{\"id\":\"call-1\",\"function\":{\"name\":\"weather\",\"arguments\":\"{}\"},\"type\":\"function\"}");
	}

	@Test
	void runAgentInputIsRead() {
		String json = """
				{
					"threadId": "thread",
					"runId": "run",
					"state": {"city": "Paris"},
					"messages": [
						{"id": "1", "role": "user", "content": "Weather?"},
						{"id": "2", "role": "assistant", "toolCalls": [
							{"id": "call-1", "type": "function", "function": {"name": "weather", "arguments": "{}"}}
						]},
						{"id": "3", "role": "tool", "content": "Sunny", "toolCallId": "call-1"}
					],
					"tools": [
						{"name": "confirm", "description": "Ask for confirmation",
							"parameters": {"type": "object", "properties": {"question": {"type": "string"}}}}
					],
					"context": [{"description": "Locale", "value": "fr-FR"}],
					"forwardedProps": {"theme": "dark"},
					"resume": [{"interruptId": "interrupt-1", "status": "resolved", "payload": "yes"}],
					"unknown": true
				}
				""";

		RunAgentInput input = this.serializer.deserialize(json, RunAgentInput.class);

		assertThat(input.threadId()).isEqualTo("thread");
		assertThat(input.runId()).isEqualTo("run");
		assertThat(input.state()).isEqualTo(Map.of("city", "Paris"));
		assertThat(input.messages()).containsExactly(new UserMessage("1", "Weather?"),
				new AssistantMessage("2", null, null,
						List.of(new ToolCall("call-1", new FunctionCall("weather", "{}")))),
				new ToolMessage("3", "Sunny", "call-1"));
		assertThat(input.tools()).containsExactly(new Tool("confirm", "Ask for confirmation",
				new ToolParameters(Map.of("question", Map.of("type", "string")), List.of())));
		assertThat(input.context()).containsExactly(new Context("Locale", "fr-FR"));
		assertThat(input.forwardedProps()).isEqualTo(Map.of("theme", "dark"));
		assertThat(input.resume()).containsExactly(new Resume("interrupt-1", ResumeStatus.RESOLVED, "yes"));
	}

	@Test
	void invalidInputIsASerializationException() {
		assertThatExceptionOfType(SerializationException.class)
			.isThrownBy(() -> this.serializer.deserialize("{\"runId\": \"run\"}", RunAgentInput.class));
		assertThatExceptionOfType(SerializationException.class).isThrownBy(() -> this.serializer.deserialize(
				"{\"threadId\": \"t\", \"runId\": \"r\", \"messages\": [{\"id\": \"1\", \"role\": \"robot\"}]}",
				RunAgentInput.class));
	}

	@Test
	void listsAreRead() {
		List<Event> events = this.serializer.deserializeList(
				"[{\"type\":\"TEXT_MESSAGE_START\",\"messageId\":\"m1\",\"role\":\"assistant\"}]", Event.class);

		assertThat(events).containsExactly(new TextMessageStartEvent("m1", Role.ASSISTANT));
	}

}
