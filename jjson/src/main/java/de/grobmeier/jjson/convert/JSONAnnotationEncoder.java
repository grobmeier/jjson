/*
 *  Copyright 2007 Christian Grobmeier 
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
package de.grobmeier.jjson.convert;

import de.grobmeier.jjson.JSONDepthLimitException;
import de.grobmeier.jjson.JSONException;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.UUID;

/**
 * Encodes annotated objects, maps, collections, and arrays as JSON.
 * Map keys may be strings, boxed primitives, UUIDs, or enum constants.
 * Enum keys use their declared names. Null and unsupported keys cause a
 * {@link JSONException}. Convert other keys to strings before encoding.
 */
public class JSONAnnotationEncoder {
    private static final int DEFAULT_MAX_DEPTH = 32;
    private static final String HEX_DIGITS = "0123456789ABCDEF";

	// Key signs
    // TODO: use already defined Openener/Closer Enums from basic decoder
    private static final String QUOTE = "\"";
	private static final String PRIMITIVE_BOOLEAN = "boolean";
	private static final String ARRAY_RIGHT = "]";
	private static final String ARRAY_LEFT = "[";
	private static final String BRACKET_RIGHT = "}";
	private static final String COLON = ":";
	private static final String COMMA = ",";
	private static final String EMTPY_STRING = "";
	private static final String BRACKET_LEFT = "{";
		
	private final String CARRIAGE_RETURN = new String(new char[] { '\\', 'r' });
	private final String LINE_FEED = new String(new char[] {'\\', '\\', 'n' });
	
	/** Default format for dates */
	private final static SimpleDateFormat DEFAULT_FORMAT = new SimpleDateFormat("dd.MM.yyyy HH:mm:ss");

	private Map<String, SimpleDateFormat> formatterPool = new HashMap<String, SimpleDateFormat>();
	
	// Special values
    private final static String NULL = "null";

    private final int maxDepth;

    /** Creates an encoder with a maximum nesting depth of 32. */
    public JSONAnnotationEncoder() {
        this(DEFAULT_MAX_DEPTH);
    }

    /**
     * Creates an encoder with the specified maximum nesting depth.
     * A root object or array has depth one. Scalar values do not increase depth.
     * Encoding is recursive. Choose a limit that fits the available thread stack.
     * @param maxDepth the maximum number of containers along one path
     * @throws IllegalArgumentException if the limit is less than one
     */
    public JSONAnnotationEncoder(int maxDepth) {
        this.maxDepth = JSONDecoder.validateMaxDepth(maxDepth);
    }
    
    public String encode(Object result) throws JSONException {
       StringBuilder builder = new StringBuilder();
       encode(result, builder, null);
       return builder.toString();
    }

    private void encode(Object result, StringBuilder builder, JSON annotation,
            Map<Object, Boolean> stack) throws JSONException {
        if (result == null) {
            builder.append(NULL);
            return;
        }

        boolean tracked = shouldTrack(result);
        if (tracked) {
            if (stack.containsKey(result)) {
                throw new JSONException("Cyclic object graph cannot be encoded as JSON");
            }
            if (stack.size() >= maxDepth) {
                JSONDepthLimitException limit = new JSONDepthLimitException(maxDepth);
                throw new JSONException(limit.getMessage(), limit);
            }
            stack.put(result, Boolean.TRUE);
        }

        try {
            encodeValue(result, builder, annotation, stack);
        } finally {
            if (tracked) {
                stack.remove(result);
            }
        }
    }
    
    /**
     * @param builder the builder object
     * @param result the result object
	 * @param annotation the json annotation
     * @throws JSONException when an error occurs
     */
    @SuppressWarnings("unchecked")
	public void encode(Object result, StringBuilder builder, JSON annotation) throws JSONException {
        encode(result, builder, annotation, new IdentityHashMap<Object, Boolean>());
    }

    @SuppressWarnings("unchecked")
    private void encodeValue(Object result, StringBuilder builder, JSON annotation,
            Map<Object, Boolean> stack) throws JSONException {
    	if(result == null) {
    		builder.append(NULL);
    	} else if(result.getClass().isAssignableFrom(String.class)) {
            encodeString(((String)result), builder, annotation);
        } else if(result.getClass().isAssignableFrom(Integer.class)) {
            encodeInteger((Integer)result, builder);
        } else if(result.getClass().isAssignableFrom(Long.class)) {
            encodeLong((Long)result, builder);
        } else if(result.getClass().isAssignableFrom(Double.class)) {
            encodeDouble((Double)result, builder);
        } else if(result.getClass().isAssignableFrom(Float.class)) {
            encodeFloat((Float)result, builder);
        } else if(result.getClass().isAssignableFrom(Short.class)) {
            encodeShort((Short)result, builder);
        } else if(result.getClass().isAssignableFrom(Byte.class)) {
            encodeByte((Byte)result, builder);
        } else if(result.getClass().isAssignableFrom(Boolean.class)) {
            encodeBoolean((Boolean)result, builder);
        } else if(hasInterface(result, Collection.class)) {
        	encodeCollection((Collection<Object>) result, builder, stack);
        } else if(hasInterface(result, Map.class)) {
        	encodeMap((Map<Object, Object>) result, builder, annotation, stack);
        } else if(result.getClass().isAssignableFrom(Date.class)) {
        	encodeDate((Date) result, builder, annotation);
        } else if(result.getClass().isArray()) {
        	encodeArray(result, builder, stack);
        } else {
            encodeObject(result, builder, stack);
        }
    }
    
    private void encodeArray(Object result, StringBuilder builder, Map<Object, Boolean> stack)
            throws JSONException {
    	builder.append(ARRAY_LEFT);
    	int length = Array.getLength(result);
    	for (int i = 0; i < length; i++) {
    		if(i > 0) {
                builder.append(COMMA);
            }
			encode(Array.get(result, i), builder, null, stack);
		}
    	builder.append(ARRAY_RIGHT);
	}

	private void encodeDate(Date result, StringBuilder builder, JSON annotation) throws JSONException {
    	String customFormat = annotation.dateFormat();
    	if(customFormat != null && !"".equals(customFormat)) {
    		SimpleDateFormat format = formatterPool.get(customFormat);
    		if(format == null) {
    			format = new SimpleDateFormat(customFormat);
    			formatterPool.put(customFormat, format);
    		}
    		encodeString(format.format(result), builder, annotation);
    	} else {
    		encodeString(DEFAULT_FORMAT.format(result), builder, annotation);
    	}
    	
    }
    
    private void encodeMap(Map<Object, Object> result, StringBuilder builder, JSON annotation,
            Map<Object, Boolean> stack) throws JSONException {
    	boolean first = true;
    	builder.append(BRACKET_LEFT);
    	Set<Entry<Object, Object>> entries = result.entrySet();
    	for (Iterator<Entry<Object, Object>> iterator = entries.iterator(); iterator.hasNext();) {
    		if(!first) {
                builder.append(COMMA);
            } else {
                first = false;
            }
			Entry<Object, Object> entry = (Entry<Object, Object>) iterator.next();
			encodeString(mapKey(entry.getKey()), builder, annotation);
			builder.append(COLON);
			encode(entry.getValue(), builder, null, stack);
		}
    	builder.append(BRACKET_RIGHT);
    }

    private String mapKey(Object key) throws JSONException {
        if (key instanceof String) {
            return (String) key;
        }
        if (key instanceof Enum<?>) {
            return ((Enum<?>) key).name();
        }
        if (key instanceof Boolean || key instanceof Character || key instanceof Byte
                || key instanceof Short || key instanceof Integer || key instanceof Long
                || key instanceof Float || key instanceof Double || key instanceof UUID) {
            return key.toString();
        }
        if (key == null) {
            throw new JSONException("JSON map keys cannot be null");
        }
        throw new JSONException("Unsupported JSON map key type: " + key.getClass().getName());
    }
    
    private void encodeCollection(Collection<Object> result, StringBuilder builder,
            Map<Object, Boolean> stack) throws JSONException {
    	boolean first = true;
    	builder.append(ARRAY_LEFT);
    	for (Iterator<Object> iterator = result.iterator(); iterator.hasNext();) {
    		 if(!first) {
                 builder.append(COMMA);
             } else {
                 first = false;
             }
    		 
			Object object = iterator.next();
			encode(object, builder, null, stack);
		}
    	builder.append(ARRAY_RIGHT);
	}

	private String encodeObject(Object c, StringBuilder builder, Map<Object, Boolean> stack)
            throws JSONException {
		if(c == null) {
			return NULL;
		}
		
        if(c.getClass().getAnnotation(JSON.class) == null) {
            return null;
        }
        
        builder.append(BRACKET_LEFT);
        
        int count = serializeFields(c, builder, stack);
        serializeMethods(c, builder, count, stack);
        builder.append(BRACKET_RIGHT);
        return builder.toString();
    }

	private int serializeFields(Object c, StringBuilder builder, Map<Object, Boolean> stack)
			throws JSONException {
		List<Field> fields = annotatedFields(c.getClass());

        int count = 0;
		boolean first = true;
        for (Field field : fields) {
			JSON annotation = field.getAnnotation(JSON.class);

			if (!first) {
				builder.append(COMMA);
			} else {
				first = false;
			}

			String methodName;
			// primitive boolean getters have is as prefix
			// Use class.getComponentType instead of this
			if (PRIMITIVE_BOOLEAN.equals(field.getType().toString())) {
				methodName = JSONReflectionUtils.createGetter(field.getName(), JSONReflectionUtils.IS);
			} else {
				methodName = JSONReflectionUtils.createGetter(field.getName(), JSONReflectionUtils.GET);
			}

			try {
				Method method = c.getClass().getMethod(methodName, (Class[])null);
				Object result = method.invoke(c, (Object[])null);

				encodeString(field.getName(), builder, annotation);
				builder.append(COLON);
				encode(result, builder, annotation, stack);

				count++;
			} catch (SecurityException e) {
				throw new JSONException(e);
			} catch (NoSuchMethodException e) {
				throw new JSONException("No appropriate getter found: " + methodName ,e);
			} catch (IllegalArgumentException e) {
				throw new JSONException(e);
			} catch (IllegalAccessException e) {
				throw new JSONException(e);
			} catch (InvocationTargetException e) {
				throw new JSONException(e);
			}


        }

        return count;
	}

    private static List<Field> annotatedFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (field.isAnnotationPresent(JSON.class)) {
                    fields.add(field);
                }
            }
        }
        return fields;
    }

	private void serializeMethods(Object c, StringBuilder builder, int count, Map<Object, Boolean> stack)
            throws JSONException {
		boolean first = (count == 0);

		for (Method method : c.getClass().getMethods()) {
		    JSON annotation = method.getAnnotation(JSON.class);
		    if (annotation == null) {
		        continue;
		    }

			if(!first) {
				builder.append(COMMA);
			} else {
				first = false;
			}

			try {
				Object result = method.invoke(c, (Object[])null);
				String name = method.getName();
				if(name.startsWith("is")) {
					name = name.replaceFirst("is", "");
					name = name.substring(0, 1).toLowerCase() + name.substring(1);
				}
				if(name.startsWith("get")) {
					name = name.replaceFirst("get", "");
					name = name.substring(0, 1).toLowerCase() + name.substring(1);
				}
				encodeString(name, builder, annotation);
				builder.append(COLON);
				encode(result, builder, annotation, stack);
			} catch (SecurityException e) {
				throw new JSONException(e);
			} catch (IllegalArgumentException e) {
				throw new JSONException(e);
			} catch (IllegalAccessException e) {
				throw new JSONException(e);
			} catch (InvocationTargetException e) {
				throw new JSONException(e);
			}
		}
	}

    private void encodeString(String string, StringBuilder result, JSON annotation) {
        if (string == null) {
            result.append(NULL);
            return;
        }

        result.append(QUOTE);
        for (int i = 0; i < string.length(); i++) {
            char value = string.charAt(i);
            switch (value) {
                case '"':
                    result.append("\\\"");
                    break;
                case '\\':
                    result.append("\\\\");
                    break;
                case '\b':
                    result.append("\\b");
                    break;
                case '\f':
                    result.append("\\f");
                    break;
                case '\n':
                    result.append("\\n");
                    break;
                case '\r':
                    result.append("\\r");
                    break;
                case '\t':
                    result.append("\\t");
                    break;
                default:
                    // Keep the historical escape format, including one escape per UTF-16 code unit.
                    if (value < 0x20 || value > 0x7f) {
                        result.append("\\u");
                        result.append(HEX_DIGITS.charAt(value >>> 12));
                        result.append(HEX_DIGITS.charAt((value >>> 8) & 0xf));
                        result.append(HEX_DIGITS.charAt((value >>> 4) & 0xf));
                        result.append(HEX_DIGITS.charAt(value & 0xf));
                    } else {
                        result.append(value);
                    }
            }
        }
        result.append(QUOTE);
    }

    private void encodeInteger(Integer integer, StringBuilder result) {
    	if(integer == null) {
            result.append(NULL);
        } else {
			result.append(EMTPY_STRING);
	        result.append(integer);
	        result.append(EMTPY_STRING);
        }
    }
    
    private void encodeByte(Byte value, StringBuilder result) {
    	if(value == null) {
            result.append(NULL);
        } else {
			result.append(EMTPY_STRING);
	        result.append(value);
	        result.append(EMTPY_STRING);
        }
    }
    
    private void encodeDouble(Double value, StringBuilder result) {
    	if(value == null) {
            result.append(NULL);
        } else {
			result.append(EMTPY_STRING);
	        result.append(value);
	        result.append(EMTPY_STRING);
        }
    }
    
    private void encodeShort(Short value, StringBuilder result) {
    	if(value == null) {
            result.append(NULL);
        } else {
			result.append(EMTPY_STRING);
	        result.append(value);
	        result.append(EMTPY_STRING);
        }
    }
    
    private void encodeFloat(Float value, StringBuilder result) {
    	if(value == null) {
            result.append(NULL);
        } else {
			result.append(EMTPY_STRING);
	        result.append(value);
	        result.append(EMTPY_STRING);
        }
    }
    
    private void encodeLong(Long longValue, StringBuilder result) {
    	if(longValue == null) {
            result.append(NULL);
        } else {
			result.append(EMTPY_STRING);
	        result.append(longValue);
	        result.append(EMTPY_STRING);
        }
    }
    
    private void encodeBoolean(Boolean b, StringBuilder result) {
    	if(b == null) {
            result.append(NULL);
    	} else {
	        result.append(EMTPY_STRING);
	        result.append(Boolean.toString(b));
	        result.append(EMTPY_STRING);
    	}
    }
    
	private boolean hasInterface(Object target, Class<?> interfaceClass) {
        return interfaceClass.isInstance(target);
    }

    private boolean shouldTrack(Object target) {
        return target.getClass().isArray()
                || hasInterface(target, Collection.class)
                || hasInterface(target, Map.class)
                || target.getClass().getAnnotation(JSON.class) != null;
    }
}
