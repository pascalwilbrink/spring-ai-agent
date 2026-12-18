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

import java.util.List;
import java.util.concurrent.Flow;

import com.agui.community.core.agent.Agent;
import com.agui.community.core.serialization.Serializer;
import org.junit.jupiter.api.Test;

import org.springframework.ai.agent.agui.server.JacksonAgUiSerializer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Tests for {@link AgUiServerAutoConfiguration}.
 *
 * @author Pascal Wilbrink
 */
class AgUiServerAutoConfigurationTests {

	private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(AgUiServerAutoConfiguration.class));

	@Test
	void singleAgentIsServedAtThePath() {
		this.contextRunner.withUserConfiguration(SingleAgentConfiguration.class).run(context -> {
			RouterFunction<ServerResponse> routes = routes(context.getBean("agUiRouting"));
			assertThat(routes(routes, "POST", "/ag-ui")).isTrue();
			assertThat(routes(routes, "GET", "/ag-ui")).isFalse();
			assertThat(routes(routes, "POST", "/ag-ui/assistant")).isFalse();
		});
	}

	@Test
	void pathCanBeConfigured() {
		this.contextRunner.withUserConfiguration(SingleAgentConfiguration.class)
			.withPropertyValues("spring.ai.agent.ag-ui.path=/api/agent")
			.run(context -> assertThat(routes(routes(context.getBean("agUiRouting")), "POST", "/api/agent")).isTrue());
	}

	@Test
	void eachOfSeveralAgentsIsServedAtItsBeanName() {
		this.contextRunner.withUserConfiguration(TwoAgentsConfiguration.class).run(context -> {
			RouterFunction<ServerResponse> routes = routes(context.getBean("agUiRouting"));
			assertThat(routes(routes, "POST", "/ag-ui/assistant")).isTrue();
			assertThat(routes(routes, "POST", "/ag-ui/planner")).isTrue();
			assertThat(routes(routes, "POST", "/ag-ui")).isFalse();
		});
	}

	@Test
	void noAgentNoRoute() {
		this.contextRunner
			.run(context -> assertThat(routes(routes(context.getBean("agUiRouting")), "POST", "/ag-ui")).isFalse());
	}

	@Test
	void jacksonSerializerByDefault() {
		this.contextRunner.run(context -> assertThat(context).hasSingleBean(JacksonAgUiSerializer.class));
	}

	@Test
	void customSerializerIsUsed() {
		this.contextRunner.withUserConfiguration(CustomSerializerConfiguration.class)
			.run(context -> assertThat(context).hasSingleBean(Serializer.class)
				.doesNotHaveBean(JacksonAgUiSerializer.class));
	}

	@Test
	void notAppliedOutsideOfAWebApplication() {
		new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgUiServerAutoConfiguration.class))
			.run(context -> assertThat(context).doesNotHaveBean("agUiRouting"));
	}

	@SuppressWarnings("unchecked")
	private static RouterFunction<ServerResponse> routes(Object bean) {
		return (RouterFunction<ServerResponse>) bean;
	}

	private static boolean routes(RouterFunction<ServerResponse> routes, String method, String path) {
		ServerRequest request = ServerRequest.create(new MockHttpServletRequest(method, path), List.of());
		return routes.route(request).isPresent();
	}

	private static Agent agent() {
		return input -> mock(Flow.Publisher.class);
	}

	@Configuration(proxyBeanMethods = false)
	static class SingleAgentConfiguration {

		@Bean
		Agent assistant() {
			return agent();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class TwoAgentsConfiguration {

		@Bean
		Agent assistant() {
			return agent();
		}

		@Bean
		Agent planner() {
			return agent();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class CustomSerializerConfiguration {

		@Bean
		Serializer customSerializer() {
			return mock(Serializer.class);
		}

	}

}
