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

package org.springframework.ai.agent.agui.server.autoconfigure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.EventType;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.ToolCallStartEvent;
import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.FunctionCall;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;
import com.agui.community.core.message.UserMessage;
import com.agui.community.core.tool.Tool;
import com.agui.community.core.tool.ToolParameters;
import org.junit.jupiter.api.Test;

import org.springframework.ai.agent.agui.server.AgUiAgent;
import org.springframework.ai.agent.agui.server.AgUiAgentAdapter;
import org.springframework.ai.agent.agui.server.JacksonAgUiSerializer;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.checkpoint.InMemoryCheckpointStore;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An agent served over HTTP with server-sent events, as an AG-UI client sees it.
 *
 * @author Pascal Wilbrink
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class AgUiServerIntegrationTests {

	private static final Tool CONFIRM_TOOL = new Tool("confirm", "Ask the user to confirm",
			new ToolParameters(Map.of("question", Map.of("type", "string")), List.of("question")));

	private final JacksonAgUiSerializer serializer = new JacksonAgUiSerializer();

	private final HttpClient httpClient = HttpClient.newHttpClient();

	@LocalServerPort
	int port;

	@Autowired
	ScriptedChatModel chatModel;

	@Test
	void eventsOfARunAreStreamed() throws Exception {
		this.chatModel.reply("Hello there");

		HttpResponse<String> response = post(input("run-1", List.of(new UserMessage("1", "Hi")), List.of()));

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type"))
			.hasValueSatisfying(contentType -> assertThat(contentType).startsWith("text/event-stream"));
		List<Event> events = events(response);
		assertThat(events).extracting(Event::type)
			.containsSubsequence(EventType.RUN_STARTED, EventType.TEXT_MESSAGE_START, EventType.TEXT_MESSAGE_CONTENT,
					EventType.TEXT_MESSAGE_END, EventType.RUN_FINISHED);
		assertThat(events).last().isEqualTo(new RunFinishedEvent("thread", "run-1", null, "Hello there", null, null));
	}

	@Test
	void frontendToolCallIsResumedByAnotherRequestWithItsResult() throws Exception {
		this.chatModel.replyWithToolCall("confirm", "{\"question\":\"Book it?\"}").reply("Booked");

		List<Event> events = events(post(input("run-2", List.of(new UserMessage("1", "Hi")), List.of(CONFIRM_TOOL))));
		assertThat(events).last().isEqualTo(new RunFinishedEvent("thread", "run-2", null, null, null, null));
		ToolCallStartEvent toolCall = events.stream()
			.filter(ToolCallStartEvent.class::isInstance)
			.map(ToolCallStartEvent.class::cast)
			.findFirst()
			.orElseThrow();
		List<Message> messages = List.of(new UserMessage("1", "Hi"),
				new AssistantMessage(toolCall.parentMessageId(), null, null,
						List.of(new ToolCall(toolCall.toolCallId(),
								new FunctionCall("confirm", "{\"question\":\"Book it?\"}")))),
				new ToolMessage("3", "{\"confirmed\":true}", toolCall.toolCallId()));
		List<Event> resumed = events(post(input("run-3", messages, List.of(CONFIRM_TOOL))));

		assertThat(resumed).last().isEqualTo(new RunFinishedEvent("thread", "run-3", null, "Booked", null, null));
	}

	@Test
	void invalidRequestIsABadRequest() throws Exception {
		HttpResponse<String> response = post("{\"runId\": \"run\"}");

		assertThat(response.statusCode()).isEqualTo(400);
	}

	private HttpResponse<String> post(RunAgentInput input) throws Exception {
		return post(this.serializer.serialize(input));
	}

	private HttpResponse<String> post(String body) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/ag-ui"))
			.header("Content-Type", "application/json")
			.header("Accept", "text/event-stream")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		return this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private List<Event> events(HttpResponse<String> response) {
		return response.body()
			.lines()
			.filter(line -> line.startsWith("data:"))
			.map(line -> this.serializer.deserialize(line.substring("data:".length()).trim(), Event.class))
			.toList();
	}

	private static RunAgentInput input(String runId, List<Message> messages, List<Tool> tools) {
		return new RunAgentInput("thread", runId, null, messages, tools, List.of(), null);
	}

	@SpringBootConfiguration
	@EnableAutoConfiguration
	static class TestApplication {

		@Bean
		ScriptedChatModel chatModel() {
			return new ScriptedChatModel();
		}

		@Bean
		AgUiAgentAdapter assistant(ScriptedChatModel chatModel) {
			return AgUiAgentAdapter
				.of(AgUiAgent.builder(ModelGraphAgent.builder(ToolCallLoop.create(), chatModel).build())
					.enable(new CheckpointFeature(new InMemoryCheckpointStore()))
					.build());
		}

	}

}
