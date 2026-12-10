/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.LinkedHashMap;

import io.usethesource.capsule.Map;
import org.junit.Test;

public class PersistentTrieMapPutAllTest {

  private static final class CountingKey {
    private final int value;
    private final int hash;
    private int hashCodeCalls;

    CountingKey(final int value, final int hash) {
      this.value = value;
      this.hash = hash;
    }

    CountingKey copy() {
      return new CountingKey(value, hash);
    }

    @Override
    public boolean equals(final Object other) {
      return other instanceof CountingKey && ((CountingKey) other).value == value;
    }

    @Override
    public int hashCode() {
      hashCodeCalls += 1;
      return hash;
    }

    @Override
    public String toString() {
      return "CountingKey " + value;
    }
  }

  private static final CountingKey SAME_VALUE_KEY = new CountingKey(1, 1);

  private static final CountingKey REPLACED_VALUE_KEY = new CountingKey(2, 2);

  private static final CountingKey SUB_NODE_KEY = new CountingKey(33, 33);

  private static final CountingKey COLLISION_KEY = new CountingKey(104, 4);

  private static final CountingKey OTHER_COLLISION_KEY = new CountingKey(204, 4);

  private static final CountingKey[] KEYS =
      {SAME_VALUE_KEY, REPLACED_VALUE_KEY, SUB_NODE_KEY, COLLISION_KEY, OTHER_COLLISION_KEY};

  private static final CountingKey NEW_KEY = new CountingKey(5, 5);

  private static final CountingKey NEW_COLLIDING_KEY = new CountingKey(304, 4);

  private static java.util.Map<CountingKey, Object> expectedEntries() {
    final java.util.Map<CountingKey, Object> expected = new HashMap<>();
    for (CountingKey k : KEYS) {
      expected.put(k, "value " + k.value);
    }
    return expected;
  }

  private static PersistentTrieMap<CountingKey, Object> fixture() {
    Map.Immutable<CountingKey, Object> map = PersistentTrieMap.of();
    for (java.util.Map.Entry<CountingKey, Object> entry : expectedEntries().entrySet()) {
      map = map.__put(entry.getKey(), entry.getValue());
    }
    return (PersistentTrieMap<CountingKey, Object>) map;
  }

  private static java.util.Map<CountingKey, Object> argumentOf(
      final Map<CountingKey, Object> map, final CountingKey... keys) {
    final java.util.Map<CountingKey, Object> entries = new LinkedHashMap<>();
    for (CountingKey k : keys) {
      final Object stored = map.get(k);
      entries.put(k.copy(), stored != null ? stored : "new " + k.value);
    }
    for (CountingKey k : entries.keySet()) {
      k.hashCodeCalls = 0;
    }
    return entries;
  }

  private static Object replaceWithEqualButDistinctValue(
      final java.util.Map<CountingKey, Object> entries, final CountingKey key) {
    final Object[] copy = new Object[1];
    entries.replaceAll((k, v) -> {
      if (k.value == key.value) {
        copy[0] = new String((String) v);
        assertEquals(v, copy[0]);
        assertNotSame(v, copy[0]);
        return copy[0];
      }
      return v;
    });
    return copy[0];
  }

  @Test
  public void putAllHashesEachKeyOnce() {
    final PersistentTrieMap<CountingKey, Object> map = fixture();
    final java.util.Map<CountingKey, Object> entries =
        argumentOf(map, SAME_VALUE_KEY, REPLACED_VALUE_KEY, COLLISION_KEY, NEW_KEY,
            NEW_COLLIDING_KEY);
    replaceWithEqualButDistinctValue(entries, REPLACED_VALUE_KEY);
    replaceWithEqualButDistinctValue(entries, COLLISION_KEY);

    final Map.Immutable<CountingKey, Object> result = map.__putAll(entries);

    assertNotSame(map, result);
    assertHashedOnce(entries);
    assertEquals("size", KEYS.length + 2, result.size());
  }

  @Test
  public void transientPutAllHashesEachKeyOnce() {
    final PersistentTrieMap<CountingKey, Object> map = fixture();
    final Map.Transient<CountingKey, Object> transientMap = map.asTransient();
    final java.util.Map<CountingKey, Object> entries =
        argumentOf(map, SAME_VALUE_KEY, REPLACED_VALUE_KEY, COLLISION_KEY, NEW_KEY,
            NEW_COLLIDING_KEY);
    replaceWithEqualButDistinctValue(entries, REPLACED_VALUE_KEY);
    replaceWithEqualButDistinctValue(entries, COLLISION_KEY);

    assertTrue("modified", transientMap.__putAll(entries));
    assertHashedOnce(entries);
    assertEquals("size", KEYS.length + 2, transientMap.size());
  }

  @Test
  public void putAllOfSameValuesHashesEachKeyOnce() {
    final PersistentTrieMap<CountingKey, Object> map = fixture();
    final java.util.Map<CountingKey, Object> entries = argumentOf(map, SAME_VALUE_KEY,
        SUB_NODE_KEY, COLLISION_KEY);

    assertSame(map, map.__putAll(entries));
    assertHashedOnce(entries);
  }

  @Test
  public void putAllOfNewKeyReportsChange() {
    assertPutAllOfNewKeyReportsChange(NEW_KEY);
  }

  @Test
  public void putAllOfNewCollidingKeyReportsChange() {
    assertPutAllOfNewKeyReportsChange(NEW_COLLIDING_KEY);
  }

  @Test
  public void putAllOfReplacedValueReportsChange() {
    final PersistentTrieMap<CountingKey, Object> map = fixture();
    final Map.Transient<CountingKey, Object> transientMap = map.asTransient();
    final java.util.Map<CountingKey, Object> entries =
        argumentOf(map, SAME_VALUE_KEY, REPLACED_VALUE_KEY);
    final Object newValue = replaceWithEqualButDistinctValue(entries, REPLACED_VALUE_KEY);

    assertTrue("modified", transientMap.__putAll(entries));
    assertSame("new value", newValue, transientMap.get(REPLACED_VALUE_KEY));
    assertEquals("size", KEYS.length, transientMap.size());
  }

  @Test
  public void putAllOfSameValuesReportsNoChange() {
    final PersistentTrieMap<CountingKey, Object> map = fixture();
    final Map.Transient<CountingKey, Object> transientMap = map.asTransient();

    assertFalse("modified", transientMap.__putAll(argumentOf(map, KEYS)));
    assertEquals("transient", expectedEntries(), transientMap);
  }

  private static void assertPutAllOfNewKeyReportsChange(final CountingKey key) {
    final PersistentTrieMap<CountingKey, Object> map = fixture();
    final Map.Transient<CountingKey, Object> transientMap = map.asTransient();
    final java.util.Map<CountingKey, Object> entries = argumentOf(map, SAME_VALUE_KEY, key);
    final java.util.Map<CountingKey, Object> expected = expectedEntries();
    expected.put(key, entries.get(key));

    assertTrue("modified", transientMap.__putAll(entries));
    assertEquals("transient", expected, transientMap);

    final Map.Immutable<CountingKey, Object> result = map.__putAll(entries);
    assertNotSame(map, result);
    assertEquals("result", expected, result);
    assertEquals("old map", expectedEntries(), map);
  }

  private static void assertHashedOnce(final java.util.Map<CountingKey, Object> entries) {
    for (CountingKey k : entries.keySet()) {
      assertEquals("hashCode calls on " + k, 1, k.hashCodeCalls);
    }
  }
}
