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

import com.dslplatform.json.DslJson;
import com.dslplatform.json.JsonReader;
import com.dslplatform.json.NumberConverter;
import java.io.IOException;
import java.io.InputStream;

final class DslInput extends CycloneDxInput {
    private final JsonReader<?> reader = new DslJson<>().newReader();
    private byte pending;

    @Override
    void start(byte[] bytes) throws IOException {
        pending = 0;
        reader.process(bytes, bytes.length);
        reader.getNextToken();
    }

    @Override
    void start(InputStream input) throws IOException {
        pending = 0;
        reader.process(input);
        reader.getNextToken();
    }

    @Override
    void object() throws IOException {
        require('{');
    }

    @Override
    String nextField() throws IOException {
        byte token = pending == 0 ? reader.getNextToken() : pending;
        pending = 0;
        if (token == '}') {
            return null;
        }
        if (token == ',') {
            reader.getNextToken();
        }
        require('"');
        return reader.readKey();
    }

    @Override
    boolean array() throws IOException {
        if (reader.wasNull()) {
            return false;
        }
        require('[');
        return true;
    }

    @Override
    boolean nextItem() throws IOException {
        if (reader.getNextToken() == ',') {
            reader.getNextToken();
        }
        return reader.last() != ']';
    }

    @Override
    String string() throws IOException {
        if (reader.wasNull()) {
            return null;
        }
        require('"');
        return reader.readString();
    }

    @Override
    long number() throws IOException {
        return NumberConverter.deserializeLong(reader);
    }

    @Override
    void skip() throws IOException {
        pending = reader.skip(); // Also consumes the delimiter after the value.
    }

    @Override
    void finish() throws IOException {
        while (reader.getCurrentIndex() < reader.length()) {
            switch (reader.read()) {
                case ' ', '\n', '\r', '\t' -> { }
                default -> throw new IOException("Unexpected trailing data");
            }
        }
    }

    @Override
    void release() {
        // The next process call rebinds the reader to another preloaded fixture.
    }

    private void require(char expected) throws IOException {
        if (reader.last() != expected) {
            throw new IOException("Expected " + expected + ", got " + (char) reader.last());
        }
    }
}
