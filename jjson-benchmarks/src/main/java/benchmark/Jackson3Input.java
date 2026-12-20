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

import java.io.IOException;
import java.io.InputStream;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.JsonFactory;

final class Jackson3Input extends CycloneDxInput {
    private static final JsonFactory FACTORY = new JsonFactory();
    private JsonParser parser;

    @Override
    void start(byte[] bytes) {
        parser = FACTORY.createParser(bytes);
        parser.nextToken();
    }

    @Override
    void start(InputStream input) throws IOException {
        parser = FACTORY.createParser(input);
        parser.nextToken();
    }

    @Override
    void object() throws IOException {
        require(JsonToken.START_OBJECT);
    }

    @Override
    String nextField() throws IOException {
        String name = parser.nextName();
        if (name == null) {
            require(JsonToken.END_OBJECT);
        } else {
            parser.nextToken();
        }
        return name;
    }

    @Override
    boolean array() throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_NULL) {
            return false;
        }
        require(JsonToken.START_ARRAY);
        return true;
    }

    @Override
    boolean nextItem() throws IOException {
        if (parser.nextToken() == null) {
            throw new IOException("Unterminated array");
        }
        return parser.currentToken() != JsonToken.END_ARRAY;
    }

    @Override
    String string() throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_NULL) {
            return null;
        }
        require(JsonToken.VALUE_STRING);
        return parser.getString();
    }

    @Override
    long number() {
        return parser.getLongValue();
    }

    @Override
    void skip() {
        parser.skipChildren();
    }

    @Override
    void finish() throws IOException {
        if (parser.nextToken() != null) {
            throw new IOException("Unexpected trailing data");
        }
    }

    @Override
    void release() {
        parser.close();
    }

    private void require(JsonToken expected) throws IOException {
        if (parser.currentToken() != expected) {
            throw new IOException("Expected " + expected);
        }
    }
}
