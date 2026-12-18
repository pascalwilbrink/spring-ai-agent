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

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Flow;

import com.agui.community.core.agent.Agent;
import com.agui.community.core.agent.RunAgentInput;
import com.agui.community.core.event.Event;
import com.agui.community.core.serialization.SerializationException;
import com.agui.community.core.serialization.Serializer;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import org.springframework.util.Assert;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * A Spring MVC functional {@link HandlerFunction} serving an AG-UI {@link Agent}, like an
 * {@link AgUiAgentAdapter}, over the AG-UI HTTP protocol: the body of the request is the
 * {@link RunAgentInput} of a run, as JSON, and the response streams the events of the run
 * as server-sent events, each one with a JSON {@code data} line.
 * <p>
 * A request that cannot be read gets a {@code 400 Bad Request} response. The run is
 * cancelled when the client goes away, or when the asynchronous request times out, after
 * the given timeout, or else the default one of Spring MVC, see
 * {@code spring.mvc.async.request-timeout} with Spring Boot, or of the server.
 *
 * <pre class="code">
 * RouterFunction&lt;ServerResponse&gt; routes = RouterFunctions.route()
 * 	.POST("/ag-ui", new AgUiWebMvcHandler(adapter))
 * 	.build();
 * </pre>
 *
 * @author Pascal Wilbrink
 */
public class AgUiWebMvcHandler implements HandlerFunction<ServerResponse> {

	private static final Log logger = LogFactory.getLog(AgUiWebMvcHandler.class);

	private final Agent agent;

	private final Serializer serializer;

	private final @Nullable Duration timeout;

	/**
	 * Create a handler serving the given agent, serializing with a default
	 * {@link JacksonAgUiSerializer}.
	 * @param agent the AG-UI agent
	 */
	public AgUiWebMvcHandler(Agent agent) {
		this(agent, new JacksonAgUiSerializer());
	}

	/**
	 * Create a handler serving the given agent.
	 * @param agent the AG-UI agent
	 * @param serializer the serializer of the AG-UI protocol types
	 */
	public AgUiWebMvcHandler(Agent agent, Serializer serializer) {
		this(agent, serializer, null);
	}

	/**
	 * Create a handler serving the given agent.
	 * @param agent the AG-UI agent
	 * @param serializer the serializer of the AG-UI protocol types
	 * @param timeout the maximum duration of a run, or {@code null} for the default
	 * timeout of asynchronous requests
	 */
	public AgUiWebMvcHandler(Agent agent, Serializer serializer, @Nullable Duration timeout) {
		Assert.notNull(agent, "agent must not be null");
		Assert.notNull(serializer, "serializer must not be null");
		this.agent = agent;
		this.serializer = serializer;
		this.timeout = timeout;
	}

	@Override
	public ServerResponse handle(ServerRequest request) throws Exception {
		RunAgentInput input;
		try {
			input = this.serializer.deserialize(request.body(String.class), RunAgentInput.class);
		}
		catch (SerializationException ex) {
			logger.debug("Invalid AG-UI request", ex);
			return ServerResponse.badRequest().build();
		}
		Flow.Publisher<Event> events = this.agent.run(input);
		if (this.timeout != null) {
			return ServerResponse.sse(sse -> events.subscribe(new SseSubscriber(sse, this.serializer)), this.timeout);
		}
		return ServerResponse.sse(sse -> events.subscribe(new SseSubscriber(sse, this.serializer)));
	}

	/**
	 * Sends the events of a run, one at a time, and cancels the run if the response
	 * completes first.
	 */
	private static final class SseSubscriber implements Flow.Subscriber<Event> {

		private final ServerResponse.SseBuilder sse;

		private final Serializer serializer;

		private volatile Flow.@Nullable Subscription subscription;

		SseSubscriber(ServerResponse.SseBuilder sse, Serializer serializer) {
			this.sse = sse;
			this.serializer = serializer;
		}

		@Override
		public void onSubscribe(Flow.Subscription subscription) {
			this.subscription = subscription;
			this.sse.onTimeout(subscription::cancel);
			this.sse.onError(error -> subscription.cancel());
			this.sse.onComplete(subscription::cancel);
			subscription.request(1);
		}

		@Override
		public void onNext(Event event) {
			Flow.Subscription subscription = this.subscription;
			Assert.state(subscription != null, "Not subscribed");
			try {
				this.sse.data(this.serializer.serialize(event));
			}
			catch (IOException | RuntimeException ex) {
				// Typically the client went away
				logger.debug("Failed to send AG-UI event, cancelling the run", ex);
				subscription.cancel();
				this.sse.error(ex);
				return;
			}
			subscription.request(1);
		}

		@Override
		public void onError(Throwable failure) {
			this.sse.error(failure);
		}

		@Override
		public void onComplete() {
			this.sse.complete();
		}

	}

}
