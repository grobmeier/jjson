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

import benchmark.generated.ProductArrayReader.Product;
import com.dslplatform.json.DslJson;
import com.dslplatform.json.JsonReader;
import com.dslplatform.json.NumberConverter;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.function.Consumer;

/** Each benchmark thread reuses one DSL-JSON reader across documents. */
final class DslProducts {
    private final JsonReader<?> reader = new DslJson<>().newReader();

    void read(InputStream input, Consumer<Product> sink) throws IOException {
        reader.process(input);
        require(reader.getNextToken(), '[');
        byte token = reader.getNextToken();
        if (token != ']') {
            while (true) {
                require(token, '{');
                sink.accept(product());
                token = reader.getNextToken();
                if (token == ']') {
                    break;
                }
                require(token, ',');
                token = reader.getNextToken();
            }
        }
        // Fixtures end at the closing bracket. Check buffered and unread bytes.
        if (reader.getCurrentIndex() != reader.length() || input.read() != -1) {
            throw new IOException("Unexpected data after the array");
        }
    }

    private Product product() throws IOException {
        Long id = null;
        String name = null;
        BigDecimal price = null;
        byte token;
        do {
            require(reader.getNextToken(), '"');
            reader.fillName();
            if (reader.wasLastName("id")) {
                reader.getNextToken();
                id = NumberConverter.deserializeLong(reader);
            } else if (reader.wasLastName("name")) {
                require(reader.getNextToken(), '"');
                name = reader.readString();
            } else if (reader.wasLastName("price")) {
                reader.getNextToken();
                price = NumberConverter.deserializeDecimal(reader);
            } else {
                reader.getNextToken();
                token = reader.skip(); // Also consumes the following delimiter.
                continue;
            }
            token = reader.getNextToken();
        } while (token == ',');
        require(token, '}');
        if (id == null || name == null || price == null) {
            throw new IOException("Incomplete product");
        }
        return new Product(id, name, price);
    }

    private static void require(byte token, char expected) throws IOException {
        if (token != expected) {
            throw new IOException("Expected " + expected + ", got " + (char) token);
        }
    }
}
