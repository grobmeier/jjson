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

import benchmark.generated.CdxReader;
import benchmark.generated.ComponentArrayReader.Component;
import benchmark.generated.GraphReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Shared handwritten projections for the Jackson 3 and DSL-JSON token readers. */
abstract class CycloneDxInput {
    abstract void start(byte[] bytes) throws IOException;
    abstract void start(InputStream input) throws IOException;
    abstract void object() throws IOException;
    abstract String nextField() throws IOException;
    abstract boolean array() throws IOException;
    abstract boolean nextItem() throws IOException;
    abstract String string() throws IOException;
    abstract long number() throws IOException;
    abstract void skip() throws IOException;
    abstract void finish() throws IOException;
    abstract void release();

    final void streamComponents(InputStream input, Consumer<Component> sink) throws IOException {
        start(input);
        try {
            if (!array()) {
                throw new IOException("Missing component array");
            }
            while (nextItem()) {
                object();
                String type = null, group = null, name = null, version = null, scope = null;
                for (String key; (key = nextField()) != null;) {
                    switch (key) {
                        case "type" -> type = string();
                        case "group" -> group = string();
                        case "name" -> name = string();
                        case "version" -> version = string();
                        case "scope" -> scope = string();
                        default -> skip();
                    }
                }
                if (type == null || group == null || name == null || version == null || scope == null) {
                    throw new IOException("Incomplete component");
                }
                sink.accept(new Component(type, group, name, version, scope));
            }
            finish();
        } finally {
            release();
        }
    }

    final CdxReader.Bom identities(byte[] bytes) throws IOException {
        start(bytes);
        try {
            object();
            String format = null, spec = null;
            CdxReader.Metadata metadata = null;
            List<CdxReader.Identity> components = null;
            for (String key; (key = nextField()) != null;) {
                switch (key) {
                    case "bomFormat" -> format = string();
                    case "specVersion" -> spec = string();
                    case "metadata" -> metadata = new CdxReader.Metadata(root(this::identity));
                    case "components" -> components = items(this::identity);
                    default -> skip();
                }
            }
            finish();
            if (format == null || spec == null || metadata == null) {
                throw new IOException("Incomplete CycloneDX document");
            }
            return new CdxReader.Bom(format, spec, metadata, components);
        } finally {
            release();
        }
    }

    final GraphReader.Graph graph(byte[] bytes) throws IOException {
        start(bytes);
        try {
            object();
            Long version = null;
            GraphReader.Metadata metadata = null;
            List<GraphReader.Component> components = null;
            List<GraphReader.Dependency> dependencies = null;
            for (String key; (key = nextField()) != null;) {
                switch (key) {
                    case "version" -> version = number();
                    case "metadata" -> metadata = new GraphReader.Metadata(root(this::component));
                    case "components" -> components = items(this::component);
                    case "dependencies" -> dependencies = items(this::dependency);
                    default -> skip();
                }
            }
            finish();
            if (version == null || metadata == null || dependencies == null) {
                throw new IOException("Incomplete dependency graph");
            }
            return new GraphReader.Graph(version, metadata, components, dependencies);
        } finally {
            release();
        }
    }

    private interface Item<T> {
        T read() throws IOException;
    }

    private <T> T root(Item<T> item) throws IOException {
        object();
        T root = null;
        for (String key; (key = nextField()) != null;) {
            if ("component".equals(key)) {
                root = item.read();
            } else {
                skip();
            }
        }
        if (root == null) {
            throw new IOException("Missing root component");
        }
        return root;
    }

    private <T> List<T> items(Item<T> item) throws IOException {
        if (!array()) {
            return null;
        }
        var values = new ArrayList<T>();
        while (nextItem()) {
            values.add(item.read());
        }
        return List.copyOf(values);
    }

    private CdxReader.Identity identity() throws IOException {
        object();
        String purl = null, group = null, name = null, version = null;
        for (String key; (key = nextField()) != null;) {
            switch (key) {
                case "purl" -> purl = string();
                case "group" -> group = string();
                case "name" -> name = string();
                case "version" -> version = string();
                default -> skip();
            }
        }
        return new CdxReader.Identity(purl, group, name, version);
    }

    private GraphReader.Component component() throws IOException {
        object();
        String ref = null, group = null, name = null, version = null, purl = null;
        for (String key; (key = nextField()) != null;) {
            switch (key) {
                case "bom-ref" -> ref = string();
                case "group" -> group = string();
                case "name" -> name = string();
                case "version" -> version = string();
                case "purl" -> purl = string();
                default -> skip();
            }
        }
        if (ref == null || name == null) {
            throw new IOException("Incomplete component");
        }
        return new GraphReader.Component(ref, group, name, version, purl);
    }

    private GraphReader.Dependency dependency() throws IOException {
        object();
        String ref = null;
        List<String> targets = null;
        for (String key; (key = nextField()) != null;) {
            switch (key) {
                case "ref" -> ref = string();
                case "dependsOn" -> targets = items(this::string);
                default -> skip();
            }
        }
        if (ref == null || targets == null) {
            throw new IOException("Incomplete dependency");
        }
        return new GraphReader.Dependency(ref, targets);
    }
}
