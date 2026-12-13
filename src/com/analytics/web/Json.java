package com.analytics.web;

import java.util.StringJoiner;

/** A tiny helper that builds JSON text, so the API code stays short and has no missing commas or quotes. */
public final class Json {
    private Json() {
    }

    public static Obj obj() {
        return new Obj();
    }

    public static Arr arr() {
        return new Arr();
    }

    /** {"key": value, ...} */
    public static final class Obj {
        private final StringJoiner joiner = new StringJoiner(",", "{", "}");

        public Obj str(String key, String value) {
            joiner.add(JsonUtil.quote(key) + ":" + (value == null ? "null" : JsonUtil.quote(value)));
            return this;
        }

        public Obj num(String key, double value) {
            joiner.add(JsonUtil.quote(key) + ":" + JsonUtil.num(value));
            return this;
        }

        public Obj num(String key, long value) {
            joiner.add(JsonUtil.quote(key) + ":" + value);
            return this;
        }

        public Obj bool(String key, boolean value) {
            joiner.add(JsonUtil.quote(key) + ":" + value);
            return this;
        }

        /** Adds already-built JSON (an Obj or an Arr). */
        public Obj raw(String key, Object json) {
            joiner.add(JsonUtil.quote(key) + ":" + json);
            return this;
        }

        @Override
        public String toString() {
            return joiner.toString();
        }
    }

    /** [item, item, ...] */
    public static final class Arr {
        private final StringJoiner joiner = new StringJoiner(",", "[", "]");

        public Arr add(Object json) {
            joiner.add(String.valueOf(json));
            return this;
        }

        @Override
        public String toString() {
            return joiner.toString();
        }
    }
}
