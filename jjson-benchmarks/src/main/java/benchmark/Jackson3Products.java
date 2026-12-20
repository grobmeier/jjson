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
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.function.Consumer;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.JsonFactory;

final class Jackson3Products {
    private static final JsonFactory FACTORY = new JsonFactory();

    static void read(InputStream input, Consumer<Product> sink) throws IOException {
        try (JsonParser parser = FACTORY.createParser(input)) {
            require(parser.nextToken(), JsonToken.START_ARRAY);
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                sink.accept(product(parser));
            }
            require(parser.nextToken(), null);
        }
    }

    private static Product product(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        Long id = null;
        String name = null;
        BigDecimal price = null;
        for (String key = parser.nextName(); key != null; key = parser.nextName()) {
            JsonToken token = parser.nextToken();
            switch (key) {
                case "id" -> {
                    require(token, JsonToken.VALUE_NUMBER_INT);
                    id = parser.getLongValue();
                }
                case "name" -> {
                    require(token, JsonToken.VALUE_STRING);
                    name = parser.getString();
                }
                case "price" -> {
                    if (!token.isNumeric()) {
                        throw new IOException("Expected a numeric price");
                    }
                    price = parser.getDecimalValue();
                }
                default -> parser.skipChildren();
            }
        }
        require(parser.currentToken(), JsonToken.END_OBJECT);
        if (id == null || name == null || price == null) {
            throw new IOException("Incomplete product");
        }
        return new Product(id, name, price);
    }

    private static void require(JsonToken token, JsonToken expected) throws IOException {
        if (token != expected) {
            throw new IOException("Expected " + expected + ", got " + token);
        }
    }
}
