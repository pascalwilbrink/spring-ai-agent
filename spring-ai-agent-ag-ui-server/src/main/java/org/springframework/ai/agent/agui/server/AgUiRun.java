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

import java.util.function.UnaryOperator;

import com.agui.community.core.agent.RunAgentInput;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

import org.springframework.ai.agent.AttributeAccessor;
import org.springframework.ai.agent.AttributeKey;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.serialization.SerializableStorage;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.util.Assert;

/**
 * The AG-UI request of a run of an {@link AgUiAgent}, and the state the agent shares with
 * the client, available to the delegate, its nodes, tools and interceptors, as an
 * attribute.
 * <p>
 * The state is the one of the request, if any, and is checkpointed with the run: when
 * resuming, the state of the request resuming the run, if any, replaces it. Changing it
 * publishes it to the client, as a {@code STATE_SNAPSHOT} event, or a {@code STATE_DELTA}
 * event with the JSON patch from the last state known by the client.
 * <p>
 * Custom events published with {@link #publishCustomEvent(String, Object)} are
 * {@code CUSTOM} events.
 *
 * <pre class="code">
 * AgUiRun run = AgUiRun.from(context);
 * Itinerary itinerary = run.updateState(Itinerary.class, current -&gt; current.withStop("Lyon"));
 * run.publishCustomEvent("progress", Map.of("percent", 50));
 * </pre>
 *
 * @author Pascal Wilbrink
 */
public final class AgUiRun {

	/**
	 * The attribute holding the AG-UI run, set by the {@link AgUiAgent}.
	 */
	public static final AttributeKey<AgUiRun> KEY = AttributeKey.of(AgUiRun.class.getName(), AgUiRun.class);

	private static final SerializableStorage.Key<JsonNode> STATE_KEY = new SerializableStorage.Key<>(
			AgUiRun.class.getName() + ".state", new ParameterizedTypeReference<>() {
			});

	private final ExecutionContext agentContext;

	private final RunAgentInput input;

	AgUiRun(ExecutionContext agentContext, RunAgentInput input) {
		this.agentContext = agentContext;
		this.input = input;
		if (input.state() != null) {
			agentContext.getStorage().set(STATE_KEY, agentContext.getJsonMapper().valueToTree(input.state()));
		}
	}

	/**
	 * Return the AG-UI run of the given context.
	 * @param context a context of the {@link AgUiAgent} or of its delegate
	 * @return the AG-UI run
	 * @throws IllegalStateException if the context is not the one of an AG-UI run
	 */
	public static AgUiRun from(ExecutionContext context) {
		return context.requireAttribute(KEY);
	}

	/**
	 * Return the AG-UI run of the given attributes, like the ones of an
	 * {@link org.springframework.ai.agent.tools.AttributeAwareToolCallback}.
	 * @param attributes the attributes of a context of the {@link AgUiAgent} or of its
	 * delegate
	 * @return the AG-UI run
	 * @throws IllegalStateException if the attributes are not the ones of an AG-UI run
	 */
	public static AgUiRun from(AttributeAccessor attributes) {
		AgUiRun run = attributes.getAttribute(KEY);
		Assert.state(run != null, "Not an AG-UI run: attribute '" + KEY.name() + "' is not available");
		return run;
	}

	/**
	 * Return the AG-UI request that started the run, or resumed it.
	 * @return the request
	 */
	public RunAgentInput getInput() {
		return this.input;
	}

	/**
	 * Return the state shared with the client, or {@code null} if none.
	 * @return the state, as JSON
	 */
	public synchronized @Nullable JsonNode getState() {
		return this.agentContext.getStorage().getOrNull(STATE_KEY);
	}

	/**
	 * Return the state shared with the client, read from JSON, or {@code null} if none.
	 * @param type the type to read the state as
	 * @return the state
	 */
	public synchronized <T> @Nullable T getState(Class<T> type) {
		JsonNode state = getState();
		return (state != null && !state.isNull()) ? this.agentContext.getJsonMapper().treeToValue(state, type) : null;
	}

	/**
	 * Replace the state shared with the client, and publish it.
	 * @param state the new state, serialized as JSON
	 */
	public synchronized void setState(Object state) {
		Assert.notNull(state, "state must not be null");
		JsonNode json = this.agentContext.getJsonMapper().valueToTree(state);
		this.agentContext.getStorage().set(STATE_KEY, json);
		this.agentContext.getPipeline().publish(new AgUiRunEvent.StateChanged(this.agentContext.getPath(), json));
	}

	/**
	 * Update the state shared with the client, and publish it.
	 * @param type the type to read the state as
	 * @param updater the function computing the new state from the current one, given
	 * {@code null} if there is none
	 * @return the new state
	 */
	public synchronized <T> T updateState(Class<T> type, UnaryOperator<@Nullable T> updater) {
		T state = updater.apply(getState(type));
		Assert.state(state != null, "The updater of the state returned null");
		setState(state);
		return state;
	}

	/**
	 * Publish an application-defined event to the client, as a {@code CUSTOM} event.
	 * @param name the name of the event
	 * @param value the value of the event, serialized as JSON, if any
	 */
	public void publishCustomEvent(String name, @Nullable Object value) {
		Assert.hasText(name, "name must not be empty");
		this.agentContext.getPipeline().publish(new AgUiRunEvent.Custom(this.agentContext.getPath(), name, value));
	}

}
