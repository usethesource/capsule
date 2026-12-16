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
import io.usethesource.capsule.generators.InstrumentedInteger;
import org.junit.Test;

public class PersistentTrieMapPutAllTest {

  private static final InstrumentedInteger SAME_VALUE_KEY = new InstrumentedInteger(1, 1);

  private static final InstrumentedInteger REPLACED_VALUE_KEY = new InstrumentedInteger(2, 2);

  private static final InstrumentedInteger SUB_NODE_KEY = new InstrumentedInteger(33, 33);

  private static final InstrumentedInteger COLLISION_KEY = new InstrumentedInteger(104, 4);

  private static final InstrumentedInteger OTHER_COLLISION_KEY = new InstrumentedInteger(204, 4);

  private static final InstrumentedInteger[] KEYS =
      {SAME_VALUE_KEY, REPLACED_VALUE_KEY, SUB_NODE_KEY, COLLISION_KEY, OTHER_COLLISION_KEY};

  private static final InstrumentedInteger NEW_KEY = new InstrumentedInteger(5, 5);

  private static final InstrumentedInteger NEW_COLLIDING_KEY = new InstrumentedInteger(304, 4);

  private static java.util.Map<InstrumentedInteger, Object> expectedEntries() {
    final java.util.Map<InstrumentedInteger, Object> expected = new HashMap<>();
    for (InstrumentedInteger k : KEYS) {
      expected.put(k, "value " + k.value());
    }
    return expected;
  }

  private static PersistentTrieMap<InstrumentedInteger, Object> fixture() {
    Map.Immutable<InstrumentedInteger, Object> map = PersistentTrieMap.of();
    for (java.util.Map.Entry<InstrumentedInteger, Object> entry : expectedEntries().entrySet()) {
      map = map.__put(entry.getKey(), entry.getValue());
    }
    return (PersistentTrieMap<InstrumentedInteger, Object>) map;
  }

  private static java.util.Map<InstrumentedInteger, Object> argumentOf(
      final Map<InstrumentedInteger, Object> map, final InstrumentedInteger... keys) {
    final java.util.Map<InstrumentedInteger, Object> entries = new LinkedHashMap<>();
    for (InstrumentedInteger k : keys) {
      final Object stored = map.get(k);
      entries.put(k.copy(), stored != null ? stored : "new " + k.value());
    }
    for (InstrumentedInteger k : entries.keySet()) {
      k.resetCalls();
    }
    return entries;
  }

  private static Object replaceWithEqualButDistinctValue(
      final java.util.Map<InstrumentedInteger, Object> entries, final InstrumentedInteger key) {
    final Object[] copy = new Object[1];
    entries.replaceAll((k, v) -> {
      if (k.value() == key.value()) {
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
    final PersistentTrieMap<InstrumentedInteger, Object> map = fixture();
    final java.util.Map<InstrumentedInteger, Object> entries =
        argumentOf(map, SAME_VALUE_KEY, REPLACED_VALUE_KEY, COLLISION_KEY, NEW_KEY,
            NEW_COLLIDING_KEY);
    replaceWithEqualButDistinctValue(entries, REPLACED_VALUE_KEY);
    replaceWithEqualButDistinctValue(entries, COLLISION_KEY);

    final Map.Immutable<InstrumentedInteger, Object> result = map.__putAll(entries);

    assertNotSame(map, result);
    assertHashedOnce(entries);
    assertEquals("size", KEYS.length + 2, result.size());
  }

  @Test
  public void transientPutAllHashesEachKeyOnce() {
    final PersistentTrieMap<InstrumentedInteger, Object> map = fixture();
    final Map.Transient<InstrumentedInteger, Object> transientMap = map.asTransient();
    final java.util.Map<InstrumentedInteger, Object> entries =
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
    final PersistentTrieMap<InstrumentedInteger, Object> map = fixture();
    final java.util.Map<InstrumentedInteger, Object> entries = argumentOf(map, SAME_VALUE_KEY,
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
    final PersistentTrieMap<InstrumentedInteger, Object> map = fixture();
    final Map.Transient<InstrumentedInteger, Object> transientMap = map.asTransient();
    final java.util.Map<InstrumentedInteger, Object> entries =
        argumentOf(map, SAME_VALUE_KEY, REPLACED_VALUE_KEY);
    final Object newValue = replaceWithEqualButDistinctValue(entries, REPLACED_VALUE_KEY);

    assertTrue("modified", transientMap.__putAll(entries));
    assertSame("new value", newValue, transientMap.get(REPLACED_VALUE_KEY));
    assertEquals("size", KEYS.length, transientMap.size());
  }

  @Test
  public void putAllOfSameValuesReportsNoChange() {
    final PersistentTrieMap<InstrumentedInteger, Object> map = fixture();
    final Map.Transient<InstrumentedInteger, Object> transientMap = map.asTransient();

    assertFalse("modified", transientMap.__putAll(argumentOf(map, KEYS)));
    assertEquals("transient", expectedEntries(), transientMap);
  }

  private static void assertPutAllOfNewKeyReportsChange(final InstrumentedInteger key) {
    final PersistentTrieMap<InstrumentedInteger, Object> map = fixture();
    final Map.Transient<InstrumentedInteger, Object> transientMap = map.asTransient();
    final java.util.Map<InstrumentedInteger, Object> entries = argumentOf(map, SAME_VALUE_KEY, key);
    final java.util.Map<InstrumentedInteger, Object> expected = expectedEntries();
    expected.put(key, entries.get(key));

    assertTrue("modified", transientMap.__putAll(entries));
    assertEquals("transient", expected, transientMap);

    final Map.Immutable<InstrumentedInteger, Object> result = map.__putAll(entries);
    assertNotSame(map, result);
    assertEquals("result", expected, result);
    assertEquals("old map", expectedEntries(), map);
  }

  private static void assertHashedOnce(final java.util.Map<InstrumentedInteger, Object> entries) {
    for (InstrumentedInteger k : entries.keySet()) {
      assertEquals("hashCode calls on " + k, 1, k.hashCodeCalls());
    }
  }
}
