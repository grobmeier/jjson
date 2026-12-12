/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package de.grobmeier.jjson;

/**
 * Indicates that a JSON object or array exceeds the configured nesting limit.
 */
public final class JSONDepthLimitException extends IllegalArgumentException {
    /** Serialization identifier shipped in JJSON 0.1.9. */
    private static final long serialVersionUID = 1L;

    public JSONDepthLimitException(int maxDepth) {
        super("Maximum JSON nesting depth of " + maxDepth + " exceeded");
    }
}
