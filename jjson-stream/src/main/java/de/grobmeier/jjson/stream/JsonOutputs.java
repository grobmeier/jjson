/*
 *  Copyright 2026 Christian Grobmeier
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 *  either express or implied. See the License for the specific
 *  language governing permissions and limitations under the License.
 */
package de.grobmeier.jjson.stream;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * An immutable output registry. Only exact runtime classes match.
 * Register field accessors where Java permits ordinary calls on the model.
 * Accessors must be safe to run for each write, including concurrent calls.
 */
public final class JsonOutputs {
    record Field(String key, Function<Object, ?> getter) {}

    private final DynamicJson config;
    private final Map<Class<?>, List<Field>> registry;

    private final boolean indented;

    JsonOutputs(DynamicJson config, Map<Class<?>, List<Field>> registry, boolean indented) {
        this.config = config;
        this.registry = registry;
        this.indented = indented;
    }

    /** Return a writer with the same exact-class registrations and two spaces per level. */
    public JsonOutputs pretty() {
        return indented ? this : new JsonOutputs(config, registry, true);
    }

    public static Builder builder(DynamicJson config) {
        return new Builder(Objects.requireNonNull(config));
    }

    public byte[] write(Object value) {
        return new DynamicWriter(config, registry, indented).encode(value);
    }

    public String writeString(Object value) {
        return new String(write(value), StandardCharsets.UTF_8);
    }

    /** Buffer and validate the full document before writing. Leave the stream open. */
    public void writeTo(Object value, OutputStream output) throws IOException {
        new DynamicWriter(config, registry, indented).writeTo(value, output);
    }

    /**
     * Write UTF-8 chunks as encoding proceeds. In addition to the buffered value types,
     * consume unregistered {@link java.util.Iterator} values once as arrays. All document
     * and value limits apply. The caller owns the iterators and the destination.
     * The destination must consume each chunk synchronously. The buffer is reused
     * only during this call. This method does not flush or close the stream.
     * Any failure can leave a prefix
     * at the destination. Use {@link #writeTo} to validate before the first write.
     *
     * @param value root value, including null
     * @param destination output stream for this document
     * @throws IOException if a destination write fails
     * @throws IllegalArgumentException if the value is invalid or exceeds a limit
     */
    public void streamTo(Object value, OutputStream destination) throws IOException {
        new DynamicWriter(config, registry, indented).streamTo(value, Objects.requireNonNull(destination));
    }

    public static final class Builder {
        private final DynamicJson config;
        private final Map<Class<?>, List<Field>> entries = new LinkedHashMap<>();

        private Builder(DynamicJson config) {
            this.config = config;
        }

        /** Each type and each JSON property name can be registered only once. */
        public <T> Builder register(Class<T> type, Consumer<Fields<T>> configure) {
            if (type.isPrimitive() || type.isArray() || type.isInterface()
                    || type == Object.class || type == String.class || type == Boolean.class
                    || Number.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type)
                    || List.class.isAssignableFrom(type)) {
                throw new IllegalArgumentException("Expected a concrete model type");
            }
            Fields<T> fields = new Fields<>(type);
            configure.accept(fields);
            if (fields.ordered.isEmpty() || fields.ordered.size() > config.maxProperties()) {
                throw new IllegalArgumentException("Invalid number of output fields");
            }
            if (entries.putIfAbsent(type, List.copyOf(fields.ordered)) != null) {
                throw new IllegalArgumentException("Output type already registered");
            }
            return this;
        }

        public JsonOutputs build() {
            return new JsonOutputs(config, Map.copyOf(entries), false);
        }
    }

    public static final class Fields<T> {
        private final Class<T> type;
        private final Set<String> names = new HashSet<>();
        private final List<Field> ordered = new ArrayList<>();

        private Fields(Class<T> type) {
            this.type = type;
        }

        /** Emit the supplied JSON name and value in registration order. Nulls are explicit. */
        public Fields<T> field(String key, Function<? super T, ?> getter) {
            Objects.requireNonNull(getter);
            if (!names.add(Objects.requireNonNull(key))) {
                throw new IllegalArgumentException("Duplicate output name");
            }
            ordered.add(new Field(key, instance -> getter.apply(type.cast(instance))));
            return this;
        }
    }
}
