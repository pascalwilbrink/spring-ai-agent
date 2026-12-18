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

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import com.agui.community.core.agent.Agent;
import com.agui.community.core.serialization.Serializer;

import org.springframework.ai.agent.agui.server.AgUiAgentAdapter;
import org.springframework.ai.agent.agui.server.AgUiWebMvcHandler;
import org.springframework.ai.agent.agui.server.JacksonAgUiSerializer;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.util.UriUtils;

/**
 * Auto-configuration serving each AG-UI {@link Agent} bean, typically an
 * {@link AgUiAgentAdapter}, with an {@link AgUiWebMvcHandler}: a single agent is served
 * with {@code POST} requests at the {@link AgUiServerProperties#getPath() path}
 * {@code /ag-ui} by default, and each of several agents at {@code /ag-ui/{beanName}}.
 * <p>
 * The protocol types are serialized with the {@link Serializer} bean, a
 * {@link JacksonAgUiSerializer} unless one is defined, and a run is cancelled after the
 * {@link AgUiServerProperties#getTimeout() timeout}, 10 minutes by default.
 *
 * @author Pascal Wilbrink
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = Type.SERVLET)
@ConditionalOnClass({ AgUiWebMvcHandler.class, RouterFunction.class })
@EnableConfigurationProperties(AgUiServerProperties.class)
public class AgUiServerAutoConfiguration {

	/**
	 * Serialize the AG-UI protocol types with Jackson.
	 * @return the serializer
	 */
	@Bean
	@ConditionalOnMissingBean(Serializer.class)
	public JacksonAgUiSerializer agUiSerializer() {
		return new JacksonAgUiSerializer();
	}

	/**
	 * Serve the AG-UI agent beans.
	 * @param beanFactory the bean factory holding the agents
	 * @param serializer the serializer of the protocol types
	 * @param properties the properties of the AG-UI server
	 * @return the routes of the agents
	 */
	@Bean
	public RouterFunction<ServerResponse> agUiRouting(ListableBeanFactory beanFactory, Serializer serializer,
			AgUiServerProperties properties) {
		Map<String, Agent> agents = beanFactory.getBeansOfType(Agent.class);
		if (agents.isEmpty()) {
			return request -> Optional.empty();
		}
		RouterFunctions.Builder routes = RouterFunctions.route();
		String path = properties.getPath();
		boolean single = agents.size() == 1;
		agents.forEach((name, agent) -> {
			String agentPath = single ? path : (path.endsWith("/") ? path : path + "/")
					+ UriUtils.encodePathSegment(name, StandardCharsets.UTF_8);
			routes.POST(agentPath, new AgUiWebMvcHandler(agent, serializer, properties.getTimeout()));
		});
		return routes.build();
	}

}
