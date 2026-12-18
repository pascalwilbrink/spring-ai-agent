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
import java.util.concurrent.atomic.AtomicInteger;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.EventType;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.ToolCallArgsEvent;
import com.agui.community.core.event.ToolCallResultEvent;
import com.agui.community.core.event.ToolCallStartEvent;
import com.agui.community.core.message.UserMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tool calls of agents published as AG-UI events, with and without model streaming.
 *
 * @author Pascal Wilbrink
 */
class AgUiToolCallTests {

	private static final RunAgentInput INPUT = new RunAgentInput("thread", "run",
			List.of(new UserMessage("1", "Weather in Paris?")), List.of());

	private static final String ARGUMENTS = "{\"city\":\"Paris\"}";

	private final ScriptedChatModel chatModel = new ScriptedChatModel().replyWithToolCall("getWeather", ARGUMENTS)
		.reply("Sunny in Paris");

	private final AtomicInteger messageIds = new AtomicInteger();

	@ParameterizedTest
	@CsvSource({ "graph, true", "graph, false", "chatclient, true", "chatclient, false" })
	void toolCallAndItsResultArePublished(String agentKind, boolean modelStreaming) {
		Agent<RunAgentInput, Object> agent = AgUiAgent.builder(agent(agentKind)).build();
		AgUiAgentAdapter adapter = AgUiAgentAdapter.builder(agent)
			.steps(false)
			.modelStreaming(modelStreaming)
			.messageIdGenerator(() -> "m" + this.messageIds.incrementAndGet())
			.build();

		List<Event> events = TestSubscriber.collect(adapter.run(INPUT));

		List<EventType> types = events.stream().map(Event::type).distinct().toList();
		assertThat(types).containsExactly(EventType.RUN_STARTED, EventType.TOOL_CALL_START, EventType.TOOL_CALL_ARGS,
				EventType.TOOL_CALL_END, EventType.TOOL_CALL_RESULT, EventType.TEXT_MESSAGE_START,
				EventType.TEXT_MESSAGE_CONTENT, EventType.TEXT_MESSAGE_END, EventType.RUN_FINISHED);
		assertThat(events).filteredOn(ToolCallStartEvent.class::isInstance)
			.singleElement()
			.isInstanceOfSatisfying(ToolCallStartEvent.class, start -> {
				assertThat(start.toolCallId()).isEqualTo("call-1");
				assertThat(start.toolCallName()).isEqualTo("getWeather");
				assertThat(start.parentMessageId()).isNotNull();
			});
		assertThat(events).filteredOn(ToolCallArgsEvent.class::isInstance)
			.containsExactly(new ToolCallArgsEvent("call-1", ARGUMENTS));
		assertThat(events).filteredOn(ToolCallResultEvent.class::isInstance)
			.singleElement()
			.isInstanceOfSatisfying(ToolCallResultEvent.class, result -> {
				assertThat(result.toolCallId()).isEqualTo("call-1");
				assertThat(result.content()).contains("Sunny in Paris");
			});
		assertThat(events).last().isEqualTo(new RunFinishedEvent("thread", "run", null, "Sunny in Paris", null, null));
	}

	@Test
	void failedToolCallHasAGenericResultAndTheRunGoesOn() {
		ScriptedChatModel chatModel = new ScriptedChatModel().replyWithToolCall("getWeather", ARGUMENTS)
			.reply("No weather today");
		Agent<String, String> assistant = ModelGraphAgent.builder(ToolCallLoop.create(), chatModel)
			.tools(new BrokenWeatherTools())
			.build();
		AgUiAgentAdapter adapter = AgUiAgentAdapter.of(AgUiAgent.builder(assistant).build());

		List<Event> events = TestSubscriber.collect(adapter.run(INPUT));

		assertThat(events).filteredOn(ToolCallResultEvent.class::isInstance)
			.singleElement()
			.isInstanceOfSatisfying(ToolCallResultEvent.class, result -> {
				assertThat(result.toolCallId()).isEqualTo("call-1");
				assertThat(result.content()).isEqualTo("The tool call failed");
			});
		assertThat(events).last()
			.isEqualTo(new RunFinishedEvent("thread", "run", null, "No weather today", null, null));
	}

	private Agent<String, String> agent(String kind) {
		if (kind.equals("graph")) {
			return ModelGraphAgent.builder(ToolCallLoop.create(), this.chatModel).tools(new WeatherTools()).build();
		}
		return ChatClientAgent.of(ChatClient.builder(this.chatModel).defaultTools(new WeatherTools()).build());
	}

	static class WeatherTools {

		@Tool(description = "Get the weather of a city")
		String getWeather(@ToolParam(description = "The city") String city) {
			return "Sunny in " + city;
		}

	}

	static class BrokenWeatherTools {

		@Tool(description = "Get the weather of a city")
		String getWeather(@ToolParam(description = "The city") String city) {
			throw new IllegalStateException("Weather service down at 10.0.0.12");
		}

	}

}
