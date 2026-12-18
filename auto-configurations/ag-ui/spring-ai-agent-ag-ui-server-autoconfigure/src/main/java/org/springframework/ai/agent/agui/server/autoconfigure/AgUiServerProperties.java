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

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.Assert;

/**
 * Configuration properties of the AG-UI server.
 *
 * @author Pascal Wilbrink
 */
@ConfigurationProperties(AgUiServerProperties.PREFIX)
public class AgUiServerProperties {

	/**
	 * The prefix of the properties.
	 */
	public static final String PREFIX = "spring.ai.agent.ag-ui";

	/**
	 * Path of the endpoint of a single AG-UI agent, or under which the endpoint of each
	 * of several agents is served, at the name of its bean.
	 */
	private String path = "/ag-ui";

	/**
	 * Maximum duration of a run, after which it is cancelled, longer than the default
	 * timeout of asynchronous requests of most servers, since agents can run for long.
	 */
	private Duration timeout = Duration.ofMinutes(10);

	public String getPath() {
		return this.path;
	}

	public void setPath(String path) {
		Assert.isTrue(path.startsWith("/"), "path must start with '/'");
		this.path = path;
	}

	public Duration getTimeout() {
		return this.timeout;
	}

	public void setTimeout(Duration timeout) {
		this.timeout = timeout;
	}

}
