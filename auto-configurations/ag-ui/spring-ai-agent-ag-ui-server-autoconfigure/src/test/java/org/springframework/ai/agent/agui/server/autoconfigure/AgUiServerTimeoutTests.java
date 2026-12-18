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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.message.UserMessage;
import org.junit.jupiter.api.Test;

import org.springframework.ai.agent.agui.server.AgUiAgent;
import org.springframework.ai.agent.agui.server.AgUiAgentAdapter;
import org.springframework.ai.agent.agui.server.JacksonAgUiSerializer;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A run outlasting the timeout of the AG-UI server is cancelled.
 *
 * @author Pascal Wilbrink
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "spring.ai.agent.ag-ui.timeout=200ms")
class AgUiServerTimeoutTests {

	static final CountDownLatch cancelled = new CountDownLatch(1);

	@LocalServerPort
	int port;

	@Test
	void runIsCancelledAfterTheTimeout() throws Exception {
		RunAgentInput input = new RunAgentInput("thread", "run", List.of(new UserMessage("1", "Hi")), List.of());
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/ag-ui"))
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(new JacksonAgUiSerializer().serialize(input)))
			.build();

		HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

		assertThat(cancelled.await(10, TimeUnit.SECONDS)).isTrue();
	}

	@SpringBootConfiguration
	@EnableAutoConfiguration
	static class TestApplication {

		@Bean
		AgUiAgentAdapter assistant() {
			ScriptedChatModel chatModel = new ScriptedChatModel().replyWhen("Hi", () -> {
				try {
					Thread.sleep(30_000);
				}
				catch (InterruptedException ex) {
					cancelled.countDown();
					Thread.currentThread().interrupt();
				}
				return new AssistantMessage("Too late");
			});
			return AgUiAgentAdapter
				.builder(AgUiAgent.builder(ModelGraphAgent.builder(ToolCallLoop.create(), chatModel).build()).build())
				.modelStreaming(false)
				.build();
		}

	}

}
