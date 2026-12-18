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
import java.util.Set;
import java.util.function.Function;

import com.agui.community.core.event.ActivityDeltaEvent;
import com.agui.community.core.event.ActivitySnapshotEvent;
import com.agui.community.core.event.CustomEvent;
import com.agui.community.core.event.Event;
import com.agui.community.core.event.EventType;
import com.agui.community.core.event.JsonPatchOperation;
import com.agui.community.core.event.MessagesSnapshotEvent;
import com.agui.community.core.event.MetaEvent;
import com.agui.community.core.event.RawEvent;
import com.agui.community.core.event.ReasoningEncryptedValueEvent;
import com.agui.community.core.event.ReasoningEndEvent;
import com.agui.community.core.event.ReasoningMessageChunkEvent;
import com.agui.community.core.event.ReasoningMessageContentEvent;
import com.agui.community.core.event.ReasoningMessageEndEvent;
import com.agui.community.core.event.ReasoningMessageStartEvent;
import com.agui.community.core.event.ReasoningStartEvent;
import com.agui.community.core.event.RunErrorEvent;
import com.agui.community.core.event.RunFinishedEvent;
import com.agui.community.core.event.RunStartedEvent;
import com.agui.community.core.event.StateDeltaEvent;
import com.agui.community.core.event.StateSnapshotEvent;
import com.agui.community.core.event.StepFinishedEvent;
import com.agui.community.core.event.StepStartedEvent;
import com.agui.community.core.event.TextMessageChunkEvent;
import com.agui.community.core.event.TextMessageContentEvent;
import com.agui.community.core.event.TextMessageEndEvent;
import com.agui.community.core.event.TextMessageStartEvent;
import com.agui.community.core.event.ToolCallArgsEvent;
import com.agui.community.core.event.ToolCallChunkEvent;
import com.agui.community.core.event.ToolCallEndEvent;
import com.agui.community.core.event.ToolCallResultEvent;
import com.agui.community.core.event.ToolCallStartEvent;
import com.agui.community.core.interrupt.InterruptOutcome;
import com.agui.community.core.interrupt.OutcomeType;
import com.agui.community.core.interrupt.ResumeStatus;
import com.agui.community.core.interrupt.RunOutcome;
import com.agui.community.core.interrupt.SuccessOutcome;
import com.agui.community.core.message.AssistantMessage;
import com.agui.community.core.message.DeveloperMessage;
import com.agui.community.core.message.Message;
import com.agui.community.core.message.ReasoningMessage;
import com.agui.community.core.message.Role;
import com.agui.community.core.message.SystemMessage;
import com.agui.community.core.message.ToolCall;
import com.agui.community.core.message.ToolMessage;
import com.agui.community.core.message.UserMessage;
import com.agui.community.core.serialization.SerializationException;
import com.agui.community.core.serialization.Serializer;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonSubTypes.Type;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import org.springframework.util.Assert;

/**
 * An AG-UI {@link Serializer} backed by a Jackson 3 {@link JsonMapper}, reading and
 * writing the AG-UI protocol types in their JSON form: events with their {@code type},
 * messages with their {@code role}, enums with their protocol values, and {@code null}
 * members omitted.
 *
 * @author Pascal Wilbrink
 */
public class JacksonAgUiSerializer implements Serializer {

	// The RFC 6902 operations whose "value" member is required, even if null
	private static final Set<String> VALUE_OPERATIONS = Set.of("add", "replace", "test");

	private final JsonMapper jsonMapper;

	/**
	 * Create a serializer with a new {@link JsonMapper}.
	 */
	public JacksonAgUiSerializer() {
		this(new JsonMapper());
	}

	/**
	 * Create a serializer with a copy of the given {@link JsonMapper}, configured for the
	 * AG-UI protocol types.
	 * @param jsonMapper the mapper to start from
	 */
	public JacksonAgUiSerializer(JsonMapper jsonMapper) {
		Assert.notNull(jsonMapper, "jsonMapper must not be null");
		this.jsonMapper = configure(jsonMapper.rebuild()).build();
	}

	/**
	 * Configure the given builder for the AG-UI protocol types.
	 * @param builder the builder to configure
	 * @return the builder
	 */
	public static JsonMapper.Builder configure(JsonMapper.Builder builder) {
		SimpleModule module = new SimpleModule("ag-ui");
		addEnum(module, Role.class, Role::value, Role::fromValue);
		addEnum(module, EventType.class, EventType::value, EventType::fromValue);
		addEnum(module, OutcomeType.class, OutcomeType::value, OutcomeType::fromValue);
		addEnum(module, ResumeStatus.class, ResumeStatus::value, ResumeStatus::fromValue);
		module.addSerializer(JsonPatchOperation.class, new JsonPatchOperationSerializer());
		return builder.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
			.addMixIn(Event.class, EventMixin.class)
			.addMixIn(Message.class, MessageMixin.class)
			.addMixIn(RunOutcome.class, RunOutcomeMixin.class)
			.addMixIn(ToolCall.class, ToolCallMixin.class)
			.addModule(module);
	}

	@Override
	public String serialize(Object value) {
		try {
			return this.jsonMapper.writeValueAsString(value);
		}
		catch (JacksonException ex) {
			throw new SerializationException("Failed to serialize " + value.getClass().getName(), ex);
		}
	}

	@Override
	public <T> T deserialize(String json, Class<T> type) {
		try {
			return this.jsonMapper.readValue(json, type);
		}
		catch (JacksonException ex) {
			throw new SerializationException("Failed to deserialize " + type.getName(), ex);
		}
	}

	@Override
	public <T> List<T> deserializeList(String json, Class<T> elementType) {
		try {
			return this.jsonMapper.readValue(json,
					this.jsonMapper.getTypeFactory().constructCollectionType(List.class, elementType));
		}
		catch (JacksonException ex) {
			throw new SerializationException("Failed to deserialize a list of " + elementType.getName(), ex);
		}
	}

	private static <E extends Enum<E>> void addEnum(SimpleModule module, Class<E> type, Function<E, String> toValue,
			Function<String, E> fromValue) {
		module.addSerializer(type, new ValueSerializer<E>() {

			@Override
			public void serialize(E value, JsonGenerator generator, SerializationContext context) {
				generator.writeString(toValue.apply(value));
			}

		});
		module.addDeserializer(type, new ValueDeserializer<E>() {

			@Override
			public E deserialize(JsonParser parser, DeserializationContext context) {
				String value = parser.getValueAsString();
				try {
					return fromValue.apply(value);
				}
				catch (IllegalArgumentException ex) {
					return context.reportInputMismatch(type, "Unknown %s value '%s'", type.getSimpleName(), value);
				}
			}

		});
	}

	/**
	 * Writes the {@code value} member of the operations requiring it, even if
	 * {@code null}, which the inclusion of non-null members only would drop.
	 */
	private static final class JsonPatchOperationSerializer extends ValueSerializer<JsonPatchOperation> {

		@Override
		public void serialize(JsonPatchOperation operation, JsonGenerator generator, SerializationContext context) {
			generator.writeStartObject();
			generator.writeStringProperty("op", operation.op());
			generator.writeStringProperty("path", operation.path());
			if (operation.from() != null) {
				generator.writeStringProperty("from", operation.from());
			}
			if (VALUE_OPERATIONS.contains(operation.op()) || operation.value() != null) {
				generator.writeName("value");
				context.writeValue(generator, operation.value());
			}
			generator.writeEndObject();
		}

	}

	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
	@JsonSubTypes({ @Type(value = RunStartedEvent.class, name = "RUN_STARTED"),
			@Type(value = RunFinishedEvent.class, name = "RUN_FINISHED"),
			@Type(value = RunErrorEvent.class, name = "RUN_ERROR"),
			@Type(value = StepStartedEvent.class, name = "STEP_STARTED"),
			@Type(value = StepFinishedEvent.class, name = "STEP_FINISHED"),
			@Type(value = TextMessageStartEvent.class, name = "TEXT_MESSAGE_START"),
			@Type(value = TextMessageContentEvent.class, name = "TEXT_MESSAGE_CONTENT"),
			@Type(value = TextMessageEndEvent.class, name = "TEXT_MESSAGE_END"),
			@Type(value = TextMessageChunkEvent.class, name = "TEXT_MESSAGE_CHUNK"),
			@Type(value = ToolCallStartEvent.class, name = "TOOL_CALL_START"),
			@Type(value = ToolCallArgsEvent.class, name = "TOOL_CALL_ARGS"),
			@Type(value = ToolCallEndEvent.class, name = "TOOL_CALL_END"),
			@Type(value = ToolCallChunkEvent.class, name = "TOOL_CALL_CHUNK"),
			@Type(value = ToolCallResultEvent.class, name = "TOOL_CALL_RESULT"),
			@Type(value = ReasoningStartEvent.class, name = "REASONING_START"),
			@Type(value = ReasoningEndEvent.class, name = "REASONING_END"),
			@Type(value = ReasoningMessageStartEvent.class, name = "REASONING_MESSAGE_START"),
			@Type(value = ReasoningMessageContentEvent.class, name = "REASONING_MESSAGE_CONTENT"),
			@Type(value = ReasoningMessageEndEvent.class, name = "REASONING_MESSAGE_END"),
			@Type(value = ReasoningMessageChunkEvent.class, name = "REASONING_MESSAGE_CHUNK"),
			@Type(value = ReasoningEncryptedValueEvent.class, name = "REASONING_ENCRYPTED_VALUE"),
			@Type(value = StateSnapshotEvent.class, name = "STATE_SNAPSHOT"),
			@Type(value = StateDeltaEvent.class, name = "STATE_DELTA"),
			@Type(value = MessagesSnapshotEvent.class, name = "MESSAGES_SNAPSHOT"),
			@Type(value = ActivitySnapshotEvent.class, name = "ACTIVITY_SNAPSHOT"),
			@Type(value = ActivityDeltaEvent.class, name = "ACTIVITY_DELTA"),
			@Type(value = RawEvent.class, name = "RAW"), @Type(value = CustomEvent.class, name = "CUSTOM"),
			@Type(value = MetaEvent.class, name = "META_EVENT") })
	private interface EventMixin {

	}

	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "role")
	@JsonSubTypes({ @Type(value = DeveloperMessage.class, name = "developer"),
			@Type(value = SystemMessage.class, name = "system"),
			@Type(value = AssistantMessage.class, name = "assistant"), @Type(value = UserMessage.class, name = "user"),
			@Type(value = ToolMessage.class, name = "tool"),
			@Type(value = ReasoningMessage.class, name = "reasoning") })
	private interface MessageMixin {

	}

	@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
	@JsonSubTypes({ @Type(value = SuccessOutcome.class, name = "success"),
			@Type(value = InterruptOutcome.class, name = "interrupt") })
	private interface RunOutcomeMixin {

	}

	private interface ToolCallMixin {

		@JsonProperty(value = "type", access = JsonProperty.Access.READ_ONLY)
		String type();

	}

}
