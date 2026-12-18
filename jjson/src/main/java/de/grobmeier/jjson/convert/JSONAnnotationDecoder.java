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

import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;

import de.grobmeier.jjson.JSONArray;
import de.grobmeier.jjson.JSONBoolean;
import de.grobmeier.jjson.JSONException;
import de.grobmeier.jjson.JSONNumber;
import de.grobmeier.jjson.JSONObject;
import de.grobmeier.jjson.JSONString;
import de.grobmeier.jjson.JSONValue;

public class JSONAnnotationDecoder {

    private final int maxDepth;

    /**
     * Creates a decoder with a maximum nesting depth of 128.
     */
    public JSONAnnotationDecoder() {
        this(JSONDecoder.DEFAULT_MAX_DEPTH);
    }

    /**
     * Creates a decoder with the specified maximum nesting depth.
     * @param maxDepth the maximum number of containers along one path
     * @throws IllegalArgumentException if the limit is less than one
     */
    public JSONAnnotationDecoder(int maxDepth) {
        this.maxDepth = JSONDecoder.validateMaxDepth(maxDepth);
    }

    public <T> T decode(Class<T> t, final String json) throws JSONException {
        JSONDecoder decoder = new JSONDecoder(json, maxDepth);
        JSONValue value;
        try {
            value = decoder.decode();
        } catch (IllegalArgumentException e) {
            throw new JSONException(e.getMessage(), e);
        }
        JSONObject source = null;
        if (!(value instanceof JSONObject)) {
            throw new JSONException("Decoder expected JSON Object String");
        } else {
            source = (JSONObject) value;
        }

        T result = null;
        try {
            result = t.newInstance();
        } catch (InstantiationException e) {
            throw new JSONException("Could not instantiate class: " + t, e);
        } catch (IllegalAccessException e) {
            throw new JSONException("Could not access class: " + t, e);
        }

        putObject(result, source);
        return result;
    }

    private void putObject(Object target, JSONObject source) throws JSONException {
        Map<String, JSONValue> values = source.getValue();
        Set<Entry<String, JSONValue>> set = values.entrySet();

        for (Entry<String, JSONValue> entry : set) {
            if (entry.getKey().isEmpty()) {
                throw new JSONException("An empty JSON key cannot name a setter");
            }
            JSONValue v = entry.getValue();
            putValue(target, JSONReflectionUtils.createSetter(entry.getKey()), v);
        }
    }

    /**
     * @param target
     * @param methodName
     * @param value
     * @throws JSONException
     */
    private void putValue(Object target, String methodName, JSONValue value) throws JSONException {
        try {
            if (value instanceof JSONString) {
                putStringValue(target, methodName, value);
            } else if (value instanceof JSONNumber) {
                putNumberValue(target, methodName, (JSONNumber) value);
            } else if (value instanceof JSONBoolean) {
                putBooleanValue(target, methodName, value);
            } else if (value instanceof JSONObject) {
                putObjectValue(target, methodName, value);
            } else if (value instanceof JSONArray) {
                putArrayValue(target, methodName, value);
            }
        } catch (SecurityException e) {
            throw new JSONException("Could not access POJO setter: " + methodName, e);
        } catch (NoSuchMethodException e) {
            throw new JSONException("Could not find POJO setter: " + methodName, e);
        } catch (IllegalArgumentException e) {
            throw new JSONException("Error putting arguments.", e);
        } catch (IllegalAccessException e) {
            throw new JSONException("Could not put argument at: " + methodName, e);
        } catch (InvocationTargetException e) {
            throw new JSONException("Could not work on object while accessing: " + methodName, e);
        } catch (ClassNotFoundException e) {
            throw new JSONException("Could not find class for: " + methodName, e);
        } catch (InstantiationException e) {
            throw new JSONException("Could not instantiate class for: " + methodName, e);
        }
    }

    private void putNumberValue(Object target, String methodName, JSONNumber value)
            throws JSONException, IllegalAccessException, InvocationTargetException {
        Method setter = null;
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(methodName) || method.getParameterCount() != 1
                    || Modifier.isStatic(method.getModifiers()) || method.isBridge() || method.isSynthetic()) {
                continue;
            }
            if (setter != null) {
                throw new JSONException("Ambiguous numeric setter " + methodName);
            }
            setter = method;
        }
        if (setter == null) {
            throw new JSONException("Missing numeric setter " + methodName);
        }
        Class<?> type = setter.getParameterTypes()[0];
        try {
            setter.invoke(target, convertNumber(value.getValue(), type));
        } catch (NumberFormatException | ArithmeticException e) {
            throw new JSONException("Cannot convert number for " + methodName + " to " + type.getName(), e);
        }
    }

    private static Number convertNumber(String text, Class<?> type) throws JSONException {
        if (type == BigInteger.class) {
            return new BigInteger(text);
        }
        BigDecimal decimal = new BigDecimal(text);
        if (type == BigDecimal.class || type == Number.class) {
            return decimal;
        }
        if (type == int.class || type == Integer.class) {
            return decimal.intValueExact();
        }
        if (type == long.class || type == Long.class) {
            return decimal.longValueExact();
        }
        if (type == short.class || type == Short.class) {
            return decimal.shortValueExact();
        }
        if (type == byte.class || type == Byte.class) {
            return decimal.byteValueExact();
        }
        if (type == double.class || type == Double.class) {
            double result = Double.parseDouble(text);
            if (!Double.isFinite(result) || (result == 0 && decimal.signum() != 0)) {
                throw new ArithmeticException("Number outside the double range");
            }
            return result;
        }
        if (type == float.class || type == Float.class) {
            float result = Float.parseFloat(text);
            if (!Float.isFinite(result) || (result == 0 && decimal.signum() != 0)) {
                throw new ArithmeticException("Number outside the float range");
            }
            return result;
        }
        throw new JSONException("Unsupported numeric setter type " + type.getName());
    }

    private void putArrayValue(Object target, String methodName, JSONValue value)
            throws  JSONException, 
                    NoSuchMethodException, 
                    IllegalAccessException, 
                    InvocationTargetException, 
                    ClassNotFoundException, 
                    InstantiationException {
        JSONArray array = (JSONArray)value;
        
        Method methodInvoke = null;
        Method[] methods = target.getClass().getMethods();
        for (Method method : methods) {
            if (method.getName().equals(methodName)) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 1) {
                    throw new JSONException("Parameters do not follow POJO bean conventions");
                } else {
                    Class<?> clazz = Class.forName(params[0].getName());
                    Object put = null;
                    if(List.class.getName().equals(clazz.getName())) {
                        // List Field
                        List<JSONValue> values = array.getValue();
                        put = new ArrayList();
                        // TODO: just strings in lists supported
                        for (JSONValue v : values) {
                            ((List)put).add(((JSONString)v).toString());
                        }
                    } else if(clazz.getComponentType() != null) {
                        // Primitive array
                        put = Array.newInstance(clazz.getComponentType(), array.getValue().size());
                        List<JSONValue> values = array.getValue();
                        int i = 0;
                        for (JSONValue v : values) {
                            Array.set(put, i, ((JSONString)v).getValue().toString());
                            i++;
                        }
                    }
                    methodInvoke = target.getClass().getMethod(methodName, clazz);
                    methodInvoke.invoke(target, put);
                }
            }
        }
    }

    private void putObjectValue(Object target, String methodName, JSONValue value)
            throws  JSONException, 
                    NoSuchMethodException, 
                    IllegalAccessException, 
                    InvocationTargetException, 
                    ClassNotFoundException, 
                    InstantiationException {
        Method methodInvoke = null;
        Method[] methods = target.getClass().getMethods();
        for (Method method : methods) {
            if (method.getName().equals(methodName)) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 1) {
                    throw new JSONException("Parameters do not follow POJO bean conventions");
                } else {
                    Class<?> clazz = Class.forName(params[0].getName());
                    Object o = clazz.newInstance();
                    putObject(o, (JSONObject)value);

                    methodInvoke = target.getClass().getMethod(methodName, clazz);
                    methodInvoke.invoke(target, o);
                }
            }
        }
    }

    /**
     * @param target
     * @param methodName
     * @param value
     * @throws NoSuchMethodException
     * @throws IllegalAccessException
     * @throws InvocationTargetException
     */
    private void putStringValue(Object target, String methodName, JSONValue value)
            throws NoSuchMethodException, IllegalAccessException, InvocationTargetException {
        Method method = target.getClass().getMethod(methodName, String.class);
        method.invoke(target, ((JSONString) value).getValue().toString());
    }

    /**
     * @param target
     * @param methodName
     * @param value
     * @throws JSONException
     * @throws NoSuchMethodException
     * @throws IllegalAccessException
     * @throws InvocationTargetException
     */
    private void putBooleanValue(Object target, String methodName, JSONValue value)
            throws JSONException, NoSuchMethodException, IllegalAccessException,
            InvocationTargetException {
        Method methodInvoke = null;
        Method[] methods = target.getClass().getMethods();
        for (Method method : methods) {
            if (method.getName().equals(methodName)) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 1) {
                    throw new JSONException("Parameters do not follow POJO bean conventions");
                } else {
                    if (Boolean.TYPE.getName().equals(params[0].getName())) {
                        methodInvoke = target.getClass().getMethod(methodName, Boolean.TYPE);
                    } else {
                        methodInvoke = target.getClass().getMethod(methodName, Boolean.class);
                    }
                }
            }
        }
        methodInvoke.invoke(target, ((JSONBoolean) value).getValue());
    }
}
