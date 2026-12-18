/*
 * Copyright © 2026 Christian Grobmeier
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package benchmark;

import benchmark.generated.CdxReader;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class JacksonProjection {
    private static final JsonFactory FACTORY = new JsonFactory();

    static CdxReader.Bom read(byte[] bytes) throws IOException {
        String bomFormat = null;
        String specVersion = null;
        CdxReader.Metadata metadata = null;
        List<CdxReader.Identity> components = null;
        try (JsonParser parser = FACTORY.createParser(bytes)) {
            require(parser.nextToken(), JsonToken.START_OBJECT);
            for (String field = parser.nextFieldName(); field != null; field = parser.nextFieldName()) {
                parser.nextToken();
                switch (field) {
                    case "bomFormat" -> bomFormat = nullableString(parser);
                    case "specVersion" -> specVersion = nullableString(parser);
                    case "metadata" -> metadata = metadata(parser);
                    case "components" -> components = components(parser);
                    default -> parser.skipChildren();
                }
            }
            require(parser.currentToken(), JsonToken.END_OBJECT);
            if (metadata == null || parser.nextToken() != null) {
                throw new IOException("Expected one BOM with metadata");
            }
        }
        return new CdxReader.Bom(bomFormat, specVersion, metadata, components);
    }

    private static CdxReader.Metadata metadata(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        CdxReader.Identity component = null;
        for (String field = parser.nextFieldName(); field != null; field = parser.nextFieldName()) {
            parser.nextToken();
            if ("component".equals(field)) {
                component = identity(parser);
            } else {
                parser.skipChildren();
            }
        }
        require(parser.currentToken(), JsonToken.END_OBJECT);
        if (component == null) {
            throw new IOException("Expected metadata.component");
        }
        return new CdxReader.Metadata(component);
    }

    private static List<CdxReader.Identity> components(JsonParser parser) throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_NULL) {
            return null;
        }
        require(parser.currentToken(), JsonToken.START_ARRAY);
        if (parser.nextToken() == JsonToken.END_ARRAY) {
            return List.of();
        }
        var components = new ArrayList<CdxReader.Identity>();
        do {
            components.add(identity(parser));
        } while (parser.nextToken() != JsonToken.END_ARRAY);
        return components;
    }

    private static CdxReader.Identity identity(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        String purl = null;
        String group = null;
        String name = null;
        String version = null;
        for (String field = parser.nextFieldName(); field != null; field = parser.nextFieldName()) {
            parser.nextToken();
            switch (field) {
                case "purl" -> purl = nullableString(parser);
                case "group" -> group = nullableString(parser);
                case "name" -> name = nullableString(parser);
                case "version" -> version = nullableString(parser);
                default -> parser.skipChildren();
            }
        }
        require(parser.currentToken(), JsonToken.END_OBJECT);
        return new CdxReader.Identity(purl, group, name, version);
    }

    private static String nullableString(JsonParser parser) throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_NULL) {
            return null;
        }
        require(parser.currentToken(), JsonToken.VALUE_STRING);
        return parser.getText();
    }

    private static void require(JsonToken actual, JsonToken expected) throws IOException {
        if (actual != expected) {
            throw new IOException("Expected " + expected + ", got " + actual);
        }
    }

    private JacksonProjection() {}
}
