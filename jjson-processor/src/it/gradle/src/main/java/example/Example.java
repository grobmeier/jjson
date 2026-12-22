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
package example;

import de.grobmeier.jjson.stream.JsonReadException;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

public class Example {
    public static void main(String[] args) {
        String list = args.length == 0 ? "components" : args[0];
        String key = args.length == 0 ? "bom-ref" : args[1];
        String start = "{\"" + list + "\":[{\"" + key + "\":\"c1\",\"revision\":1";
        check(start + ",\"version\":\"1\"}]}", "1");
        if (args.length < 3) {
            check(start + "}]}", null);
            check(start + ",\"version\":null}]}", null);
        } else {
            reject(start + "}]}", JsonReadException.Code.REQUIRED, "/" + list + "/0/version");
            reject(start + ",\"version\":null}]}", JsonReadException.Code.TYPE, "/" + list + "/0/version");
        }
        System.out.println("Read " + list + " with key " + key);
    }

    private static void check(String json, String version) {
        Bom bom = BomReader.read(json.getBytes(UTF_8));
        if (!bom.equals(BomReader.read(BomWriter.write(bom)))) {
            throw new AssertionError("Generated writer and reader disagree");
        }
        if (!bom.equals(new Bom(List.of(new Component("c1", 1, version))))) {
            throw new AssertionError(bom);
        }
    }

    private static void reject(String json, JsonReadException.Code code, String pointer) {
        try {
            BomReader.read(json.getBytes(UTF_8));
            throw new AssertionError("Expected " + code);
        } catch (JsonReadException error) {
            if (error.getCode() != code || !pointer.equals(error.getPointer())) {
                throw new AssertionError(error);
            }
        }
    }
}
