// SPDX-License-Identifier: Apache-2.0
package io.ringloom.framework.serialization;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry of named, typed encoders, decoders, and flyweight decoders available to generated
 * code.
 *
 * <p>Lookups prefer an exact payload type match and then fall back to the most specific
 * assignable registration for the same serializer name. Built instances are immutable and safe for
 * concurrent lookups across threads.
 */
public final class SerializerRegistry {

    public static final SerializerRegistry EMPTY = new Builder().build();

    private final FrozenRegistry<MessageEncoder<?>> encoders;
    private final FrozenRegistry<MessageDecoder<?>> decoders;
    private final FrozenRegistry<FlyweightDecoder<?>> flyweights;

    private SerializerRegistry(Builder builder) {
        this.encoders = builder.encoders.freeze();
        this.decoders = builder.decoders.freeze();
        this.flyweights = builder.flyweights.freeze();
    }

    public static Builder builder() {
        return new Builder();
    }

    @SuppressWarnings("unchecked")
    public <T> MessageEncoder<T> encoder(String name, Class<T> type) {
        return (MessageEncoder<T>) lookup(encoders, requireName(name), Objects.requireNonNull(type, "type"));
    }

    @SuppressWarnings("unchecked")
    public <T> MessageDecoder<T> decoder(String name, Class<T> type) {
        return (MessageDecoder<T>) lookup(decoders, requireName(name), Objects.requireNonNull(type, "type"));
    }

    @SuppressWarnings("unchecked")
    public <T> FlyweightDecoder<T> flyweight(String name, Class<T> type) {
        return (FlyweightDecoder<T>) lookup(flyweights, requireName(name), Objects.requireNonNull(type, "type"));
    }

    /**
     * Copies all registered serializers into another builder.
     *
     * @param builder the target builder
     */
    public void registerInto(Builder builder) {
        Objects.requireNonNull(builder, "builder");
        builder.encoders.putAll(encoders);
        builder.decoders.putAll(decoders);
        builder.flyweights.putAll(flyweights);
    }

    private static <T> T lookup(FrozenRegistry<T> values, String name, Class<?> requestedType) {
        return values.lookup(name, requestedType);
    }

    public static final class Builder {

        private final MutableRegistry<MessageEncoder<?>> encoders = new MutableRegistry<>();
        private final MutableRegistry<MessageDecoder<?>> decoders = new MutableRegistry<>();
        private final MutableRegistry<FlyweightDecoder<?>> flyweights = new MutableRegistry<>();

        public <T> Builder encoder(String name, Class<T> type, MessageEncoder<? super T> encoder) {
            encoders.put(
                    requireName(name),
                    Objects.requireNonNull(type, "type"),
                    Objects.requireNonNull(encoder, "encoder"));
            return this;
        }

        public <T> Builder decoder(String name, Class<T> type, MessageDecoder<? extends T> decoder) {
            decoders.put(
                    requireName(name),
                    Objects.requireNonNull(type, "type"),
                    Objects.requireNonNull(decoder, "decoder"));
            return this;
        }

        public <T> Builder flyweight(String name, Class<T> type, FlyweightDecoder<? extends T> decoder) {
            flyweights.put(
                    requireName(name),
                    Objects.requireNonNull(type, "type"),
                    Objects.requireNonNull(decoder, "decoder"));
            return this;
        }

        public Builder module(SerializerModule module) {
            Objects.requireNonNull(module, "module").register(this);
            return this;
        }

        public SerializerRegistry build() {
            return new SerializerRegistry(this);
        }
    }

    private static final class MutableRegistry<T> {
        private final Map<String, Map<Class<?>, T>> values = new HashMap<>();

        private void put(String name, Class<?> type, T value) {
            values.computeIfAbsent(name, ignored -> new HashMap<>()).put(type, value);
        }

        private void putAll(FrozenRegistry<T> source) {
            for (Map.Entry<String, Bucket<T>> sourceEntry : source.buckets.entrySet()) {
                values.computeIfAbsent(sourceEntry.getKey(), ignored -> new HashMap<>())
                        .putAll(sourceEntry.getValue().exact());
            }
        }

        private FrozenRegistry<T> freeze() {
            Map<String, Bucket<T>> frozen = HashMap.newHashMap(values.size());
            for (Map.Entry<String, Map<Class<?>, T>> entry : values.entrySet()) {
                frozen.put(entry.getKey(), new Bucket<>(Map.copyOf(entry.getValue())));
            }
            return new FrozenRegistry<>(Map.copyOf(frozen));
        }
    }

    private static final class FrozenRegistry<T> {
        private final Map<String, Bucket<T>> buckets;

        private FrozenRegistry(Map<String, Bucket<T>> buckets) {
            this.buckets = buckets;
        }

        private T lookup(String name, Class<?> requestedType) {
            Bucket<T> bucket = buckets.get(name);
            return bucket == null ? null : bucket.lookup(requestedType);
        }
    }

    private static final class Bucket<T> {
        private static final Object MISSING = new Object();

        private final Map<Class<?>, T> exact;
        private final ConcurrentHashMap<Class<?>, Object> resolved = new ConcurrentHashMap<>();

        private Bucket(Map<Class<?>, T> exact) {
            this.exact = exact;
        }

        private Map<Class<?>, T> exact() {
            return exact;
        }

        @SuppressWarnings("unchecked")
        private T lookup(Class<?> requestedType) {
            T direct = exact.get(requestedType);
            if (direct != null) {
                return direct;
            }
            Object cached = resolved.get(requestedType);
            if (cached != null) {
                return cached == MISSING ? null : (T) cached;
            }
            T best = resolveAssignable(requestedType);
            resolved.putIfAbsent(requestedType, best == null ? MISSING : best);
            return best;
        }

        private T resolveAssignable(Class<?> requestedType) {
            Class<?> bestType = null;
            T best = null;
            for (Map.Entry<Class<?>, T> entry : exact.entrySet()) {
                Class<?> candidate = entry.getKey();
                if (!candidate.isAssignableFrom(requestedType)) {
                    continue;
                }
                if (bestType == null || bestType.isAssignableFrom(candidate)) {
                    bestType = candidate;
                    best = entry.getValue();
                }
            }
            return best;
        }
    }

    private static String requireName(String name) {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("serializer name must not be blank");
        }
        return name;
    }
}
