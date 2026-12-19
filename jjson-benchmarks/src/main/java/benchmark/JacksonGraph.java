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
package benchmark;

import benchmark.generated.GraphReader.Component;
import benchmark.generated.GraphReader.Dependency;
import benchmark.generated.GraphReader.Graph;
import benchmark.generated.GraphReader.Metadata;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Independent streaming projection for the published graph fixtures. */
final class JacksonGraph {
    private static final JsonFactory FACTORY = new JsonFactory();

    private JacksonGraph() {}

    static Graph read(byte[] bytes) throws IOException {
        Long version = null;
        Metadata metadata = null;
        List<Component> components = null;
        List<Dependency> dependencies = null;
        try (JsonParser parser = FACTORY.createParser(bytes)) {
            require(parser.nextToken(), JsonToken.START_OBJECT);
            for (String key; (key = parser.nextFieldName()) != null;) {
                parser.nextToken();
                switch (key) {
                    case "version" -> version = parser.getLongValue();
                    case "metadata" -> metadata = metadata(parser);
                    case "components" -> components = array(parser, JacksonGraph::component);
                    case "dependencies" -> dependencies = array(parser, JacksonGraph::dependency);
                    default -> parser.skipChildren();
                }
            }
            require(parser.currentToken(), JsonToken.END_OBJECT);
            if (version == null || metadata == null || dependencies == null || parser.nextToken() != null) {
                throw new IOException("Expected one graph with version, metadata and dependencies");
            }
        }
        return new Graph(version, metadata, components, dependencies);
    }

    private static Metadata metadata(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        Component root = null;
        for (String key; (key = parser.nextFieldName()) != null;) {
            parser.nextToken();
            if ("component".equals(key)) {
                root = component(parser);
            } else {
                parser.skipChildren();
            }
        }
        require(parser.currentToken(), JsonToken.END_OBJECT);
        if (root == null) {
            throw new IOException("Missing root component");
        }
        return new Metadata(root);
    }

    private static Component component(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        String ref = null, group = null, name = null, version = null, purl = null;
        for (String key; (key = parser.nextFieldName()) != null;) {
            parser.nextToken();
            switch (key) {
                case "bom-ref" -> ref = string(parser);
                case "group" -> group = string(parser);
                case "name" -> name = string(parser);
                case "version" -> version = string(parser);
                case "purl" -> purl = string(parser);
                default -> parser.skipChildren();
            }
        }
        require(parser.currentToken(), JsonToken.END_OBJECT);
        if (ref == null || name == null) {
            throw new IOException("Incomplete component");
        }
        return new Component(ref, group, name, version, purl);
    }

    private static Dependency dependency(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        String ref = null;
        List<String> targets = null;
        for (String key; (key = parser.nextFieldName()) != null;) {
            parser.nextToken();
            switch (key) {
                case "ref" -> ref = string(parser);
                case "dependsOn" -> targets = array(parser, JacksonGraph::string);
                default -> parser.skipChildren();
            }
        }
        require(parser.currentToken(), JsonToken.END_OBJECT);
        if (ref == null || targets == null) {
            throw new IOException("Incomplete dependency");
        }
        return new Dependency(ref, targets);
    }

    private interface Item<T> {
        T read(JsonParser parser) throws IOException;
    }

    private static <T> List<T> array(JsonParser parser, Item<T> item) throws IOException {
        require(parser.currentToken(), JsonToken.START_ARRAY);
        var values = new ArrayList<T>();
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            values.add(item.read(parser));
        }
        return values;
    }

    private static String string(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.VALUE_STRING);
        return parser.getText();
    }

    private static void require(JsonToken actual, JsonToken expected) throws IOException {
        if (actual != expected) {
            throw new IOException("Expected " + expected + ", got " + actual);
        }
    }
}
