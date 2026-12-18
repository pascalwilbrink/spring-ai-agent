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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import com.agui.community.core.event.Event;
import org.jspecify.annotations.Nullable;

/**
 * A {@link Flow.Subscriber} collecting AG-UI events, with unbounded demand.
 *
 * @author Pascal Wilbrink
 */
class TestSubscriber implements Flow.Subscriber<Event> {

	private final List<Event> events = new ArrayList<>();

	private final CompletableFuture<List<Event>> completion = new CompletableFuture<>();

	private volatile Flow.@Nullable Subscription subscription;

	/**
	 * Subscribe to the given publisher, and return its events once it completed.
	 */
	static List<Event> collect(Flow.Publisher<Event> publisher) {
		TestSubscriber subscriber = new TestSubscriber();
		publisher.subscribe(subscriber);
		return subscriber.await();
	}

	@Override
	public void onSubscribe(Flow.Subscription subscription) {
		this.subscription = subscription;
		subscription.request(Long.MAX_VALUE);
	}

	@Override
	public synchronized void onNext(Event event) {
		this.events.add(event);
	}

	@Override
	public synchronized void onError(Throwable failure) {
		this.completion.completeExceptionally(failure);
	}

	@Override
	public synchronized void onComplete() {
		this.completion.complete(List.copyOf(this.events));
	}

	synchronized List<Event> events() {
		return List.copyOf(this.events);
	}

	void cancel() {
		Flow.Subscription subscription = this.subscription;
		if (subscription != null) {
			subscription.cancel();
		}
	}

	List<Event> await() {
		try {
			return this.completion.get(10, TimeUnit.SECONDS);
		}
		catch (Exception ex) {
			throw new IllegalStateException("No completion of the events", ex);
		}
	}

}
