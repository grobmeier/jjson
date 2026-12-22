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

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class JsonOutputsTest {
    record Label(String text, String privateId) {}
    static class Bean {
        String name() { return "abc"; }
        public String getHidden() { throw new AssertionError(); }
    }
    static class Child extends Bean {}
    static class Node { Object child; }
    private static JsonOutputs.Builder builder() { return JsonOutputs.builder(DynamicJson.DEFAULT); }

    @Test public void onlyExplicitFieldsInOrder() {
        var codec = builder().register(Label.class, f -> f.field("a\"b",Label::text))
                .register(Child.class,f->f.field("name",Child::name).field("size",c->c.name().length())).build();
        var input = Map.of("models",List.of(new Label(null,"hidden"),new Child()));
        assertEquals("{\"models\":[{\"a\\\"b\":null},{\"name\":\"abc\",\"size\":3}]}",codec.writeString(input));
        assertThrows(IllegalArgumentException.class, () -> codec.write(new Bean()));
    }

    @Test public void exactMatchAndBuilderIsolation() {
        var builder = builder().register(Bean.class, f -> f.field("name",Bean::name));
        var outputs = builder.build();
        builder.register(Child.class, f -> f.field("name",Child::name));
        assertThrows(IllegalArgumentException.class, () -> outputs.write(new Child()));
        assertThrows(IllegalArgumentException.class, () -> outputs.write(Map.of("label",new Label("x","y"))));
        assertThrows(IllegalArgumentException.class, () -> builder.register(Bean.class,f->f.field("x",Bean::name)));
        assertThrows(IllegalArgumentException.class, () -> builder.register(Label.class,f->f.field("x",Label::text)
                .field("x",Label::privateId)));
    }

    @Test public void tracksCyclesAcrossModelsAndDynamicContainers() {
        var codec = builder().register(Node.class,f->f.field("item",n->n.child)).build();
        var n = new Node();
        n.child = List.of(Map.of("back",n));
        assertThrows(IllegalArgumentException.class, () -> codec.write(n));
        n.child = null;
        assertEquals("[{\"item\":null},{\"item\":null}]",codec.writeString(List.of(n,n)));
    }

    @Test public void checksModelDepthKeyAndValueLimits() {
        var small = new DynamicJson(32,new JsonReadLimits(1,3,5),1,3);
        var codec = JsonOutputs.builder(small).register(Label.class,f->f.field("key",Label::text)).build();
        assertEquals("{\"key\":\"abc\"}",codec.writeString(new Label("abc","")));
        assertThrows(IllegalArgumentException.class, () -> codec.write(List.of(new Label("a",""))));
        assertThrows(IllegalArgumentException.class, () -> codec.write(new Label("abcd","")));
        assertThrows(IllegalArgumentException.class, () -> JsonOutputs.builder(small)
                .register(Label.class,f->f.field("x",Label::text).field("y",Label::text)));
        var longKey = JsonOutputs.builder(small).register(Label.class,f->f.field("long",Label::text)).build();
        assertThrows(IllegalArgumentException.class, () -> longKey.write(new Label("a","")));
    }

    @Test public void exposesNoPartialDocumentOnGetterFailure() {
        var codec = builder().register(Bean.class,f->f.field("ok",Bean::name)
                .field("fails",b->{ throw new IllegalStateException(); })).build();
        var destination = new ByteArrayOutputStream();
        assertThrows(IllegalStateException.class, () -> codec.writeTo(List.of(new Bean()),destination));
        assertEquals(0,destination.size());
    }
}
