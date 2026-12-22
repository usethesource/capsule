/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.StableHashCode;
import io.usethesource.capsule.Vector;
import io.usethesource.capsule.generators.CollidableInteger;
import org.junit.Test;

public class PersistentTrieMapTransientTest {

  private static final class HashCodeFailure extends RuntimeException {
  }

  private static final class UnhashableValue implements StableHashCode {
    @Override
    public int hashCode() {
      throw new HashCodeFailure();
    }

    @Override
    public String toString() {
      return "UnhashableValue";
    }
  }

  private static final class ValueThatStopsHashing implements StableHashCode {
    private boolean failing;

    @Override
    public int hashCode() {
      if (failing) {
        throw new HashCodeFailure();
      }
      return 42;
    }

    @Override
    public String toString() {
      return "ValueThatStopsHashing";
    }
  }

  private static final class UnmarkedUnhashableValue {
    @Override
    public int hashCode() {
      throw new HashCodeFailure();
    }
  }

  private static CollidableInteger key(int value) {
    return new CollidableInteger(value, value);
  }

  private static CollidableInteger collidingKey(int value) {
    return new CollidableInteger(value, 1);
  }

  private static final CollidableInteger[] NODE_KEYS = {key(1), key(2), key(33)};

  private static final CollidableInteger[] COLLISION_KEYS = {collidingKey(11), collidingKey(12)};

  private static final CollidableInteger[] SUBNODE_KEYS =
      {key(1), key(33), key(65), key(97), key(2), key(3)};

  private static final CollidableInteger[] THREE_COLLISION_KEYS =
      {collidingKey(11), collidingKey(12), collidingKey(13)};

  @Test
  public void nullValueForExistingKeyIsStored() {
    assertPutStoresTheValue(NODE_KEYS, key(2), null);
  }

  @Test
  public void nullValueForNewKeyIsStored() {
    assertPutStoresTheValue(NODE_KEYS, key(65), null);
  }

  @Test
  public void nullValueForExistingKeyInCollisionNodeIsStored() {
    assertPutStoresTheValue(COLLISION_KEYS, collidingKey(11), null);
  }

  @Test
  public void nullValueForNewKeyInCollisionNodeIsStored() {
    assertPutStoresTheValue(COLLISION_KEYS, collidingKey(13), null);
  }

  @Test
  public void failingValueHashCodeForExistingKeyLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(NODE_KEYS, key(2), new UnhashableValue(),
        HashCodeFailure.class);
  }

  @Test
  public void failingValueHashCodeForNewKeyLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(NODE_KEYS, key(65), new UnhashableValue(),
        HashCodeFailure.class);
  }

  @Test
  public void failingValueHashCodeForExistingKeyInCollisionNodeLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(COLLISION_KEYS, collidingKey(11),
        new UnhashableValue(), HashCodeFailure.class);
  }

  @Test
  public void failingValueHashCodeForNewKeyInCollisionNodeLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(COLLISION_KEYS, collidingKey(13),
        new UnhashableValue(), HashCodeFailure.class);
  }

  @Test
  public void failingStoredValueHashCodeOnReplaceLeavesTransientUnchanged() {
    assertFailedEditLeavesTransientUnchanged(NODE_KEYS, key(2), true, false);
  }

  @Test
  public void failingStoredValueHashCodeOnReplaceInCollisionNodeLeavesTransientUnchanged() {
    assertFailedEditLeavesTransientUnchanged(COLLISION_KEYS, collidingKey(11), true, false);
  }

  @Test
  public void failingStoredValueHashCodeOnRemoveLeavesTransientUnchanged() {
    assertFailedEditLeavesTransientUnchanged(SUBNODE_KEYS, key(65), false, false);
  }

  @Test
  public void failingStoredValueHashCodeOnRemoveInCollisionNodeLeavesTransientUnchanged() {
    assertFailedEditLeavesTransientUnchanged(THREE_COLLISION_KEYS, collidingKey(11), false, false);
  }

  @Test
  public void failingStoredValueHashCodeInATransientWithAnUnstableValueLeavesTransientUnchanged() {
    assertFailedEditLeavesTransientUnchanged(NODE_KEYS, key(2), true, true);
    assertFailedEditLeavesTransientUnchanged(COLLISION_KEYS, collidingKey(11), true, true);
    assertFailedEditLeavesTransientUnchanged(SUBNODE_KEYS, key(65), false, true);
    assertFailedEditLeavesTransientUnchanged(THREE_COLLISION_KEYS, collidingKey(11), false, true);
  }

  private static void assertFailedEditLeavesTransientUnchanged(final CollidableInteger[] keys,
      final CollidableInteger key, final boolean replace, final boolean withUnstableValue) {
    final java.util.Map<CollidableInteger, Object> expected = new HashMap<>();
    final Map.Transient<CollidableInteger, Object> map = PersistentTrieMap.transientOf();
    Map.Immutable<CollidableInteger, Object> reference = PersistentTrieMap.of();
    final ValueThatStopsHashing stored = new ValueThatStopsHashing();

    for (CollidableInteger k : keys) {
      final Object v = k.equals(key) ? stored : "value " + k.value();
      expected.put(k, v);
      map.__put(k, v);
      reference = reference.__put(k, v);
    }
    if (withUnstableValue) {
      final Object unstable = new ArrayList<>(List.of(1000));
      expected.put(key(1000), unstable);
      map.__put(key(1000), unstable);
      reference = reference.__put(key(1000), unstable);
    }
    assertEquals("the transient caches its hash code", !withUnstableValue,
        ((PersistentTrieMap.TransientTrieMap<?, ?>) map).hasCachedHashCode());

    stored.failing = true;
    if (replace) {
      assertThrows(HashCodeFailure.class, () -> map.__put(key, "new value"));
    } else {
      assertThrows(HashCodeFailure.class, () -> map.__remove(key));
    }
    stored.failing = false;

    final Object probe = replace ? "new value" : stored;
    assertSameEntries("transient", expected, key, probe, map);

    final Map.Immutable<CollidableInteger, Object> frozen = map.freeze();
    assertSameEntries("frozen map", expected, key, probe, frozen);
    assertEquals("frozen map", reference, frozen);
  }

  @Test
  public void failingVectorElementHashCodeForExistingKeyLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(NODE_KEYS, key(2), unhashableVector(),
        HashCodeFailure.class);
  }

  @Test
  public void failingVectorElementHashCodeForNewKeyLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(NODE_KEYS, key(65), unhashableVector(),
        HashCodeFailure.class);
  }

  @Test
  public void failingVectorElementHashCodeForExistingKeyInCollisionNodeLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(COLLISION_KEYS, collidingKey(11), unhashableVector(),
        HashCodeFailure.class);
  }

  @Test
  public void failingVectorElementHashCodeForNewKeyInCollisionNodeLeavesTransientUnchanged() {
    assertFailedPutLeavesTransientUnchanged(COLLISION_KEYS, collidingKey(13), unhashableVector(),
        HashCodeFailure.class);
  }

  @Test
  public void valueWithoutAStableHashCodeIsPutWithoutHashing() {
    final Object[][] cases = {
        {NODE_KEYS, key(2)}, {NODE_KEYS, key(65)},
        {COLLISION_KEYS, collidingKey(11)}, {COLLISION_KEYS, collidingKey(13)}};
    for (Object[] row : cases) {
      final CollidableInteger[] keys = (CollidableInteger[]) row[0];
      final CollidableInteger key = (CollidableInteger) row[1];
      final String label = "key " + key.value();
      final java.util.Map<CollidableInteger, Object> expected = new HashMap<>();
      final Map.Transient<CollidableInteger, Object> map = PersistentTrieMap.transientOf();
      for (CollidableInteger k : keys) {
        expected.put(k, "value " + k.value());
        map.__put(k, "value " + k.value());
      }
      final UnmarkedUnhashableValue value = new UnmarkedUnhashableValue();
      expected.put(key, value);
      map.__put(key, value);

      assertEquals(label + " size", expected.size(), map.size());
      assertSame(label + " get", value, map.get(key));
      assertThrows(label + " hashCode", HashCodeFailure.class, map::hashCode);
      final Map.Immutable<CollidableInteger, Object> frozen = map.freeze();
      assertEquals(label + " frozen map size", expected.size(), frozen.size());
      assertSame(label + " frozen map get", value, frozen.get(key));
      assertThrows(label + " frozen map hashCode", HashCodeFailure.class, frozen::hashCode);
    }
  }

  @Test
  public void storedValueWithoutAStableHashCodeIsReplacedAndRemovedWithoutHashing() {
    final Object[][] cases = {
        {NODE_KEYS, key(2)}, {COLLISION_KEYS, collidingKey(11)},
        {SUBNODE_KEYS, key(65)}, {THREE_COLLISION_KEYS, collidingKey(11)}};
    for (Object[] row : cases) {
      for (boolean replace : new boolean[] {true, false}) {
        final CollidableInteger[] keys = (CollidableInteger[]) row[0];
        final CollidableInteger key = (CollidableInteger) row[1];
        final String label = "key " + key.value() + (replace ? ", replace" : ", remove");
        final java.util.Map<CollidableInteger, Object> expected = new HashMap<>();
        final Map.Transient<CollidableInteger, Object> map = PersistentTrieMap.transientOf();
        for (CollidableInteger k : keys) {
          final Object v = k.equals(key) ? new UnmarkedUnhashableValue() : "value " + k.value();
          expected.put(k, v);
          map.__put(k, v);
        }

        if (replace) {
          expected.put(key, "new value");
          map.__put(key, "new value");
        } else {
          expected.remove(key);
          map.__remove(key);
        }

        assertEquals(label, expected, map);
        assertEquals(label + " hashCode", expected.hashCode(), map.hashCode());
        final Map.Immutable<CollidableInteger, Object> frozen = map.freeze();
        assertEquals(label + " frozen map", expected, frozen);
        assertEquals(label + " frozen map hashCode", expected.hashCode(), frozen.hashCode());
      }
    }
  }

  private static Vector.Immutable<Object> unhashableVector() {
    return Vector.Immutable.of(new UnhashableValue());
  }

  private static void assertPutStoresTheValue(final CollidableInteger[] keys,
      final CollidableInteger key, final Object value) {
    final java.util.Map<CollidableInteger, Object> expected = new HashMap<>();
    final Map.Transient<CollidableInteger, Object> map = PersistentTrieMap.transientOf();
    Map.Immutable<CollidableInteger, Object> reference = PersistentTrieMap.of();

    for (CollidableInteger k : keys) {
      final String v = "value " + k.value();
      expected.put(k, v);
      map.__put(k, v);
      reference = reference.__put(k, v);
    }

    expected.put(key, value);
    map.__put(key, value);
    reference = reference.__put(key, value);

    assertSameEntries("transient", expected, key, value, map);
    assertEquals("transient hashCode", expected.hashCode(), map.hashCode());

    final Map.Immutable<CollidableInteger, Object> frozen = map.freeze();
    assertSameEntries("frozen map", expected, key, value, frozen);
    assertEquals("frozen map", reference, frozen);
    assertEquals("frozen map hashCode", expected.hashCode(), frozen.hashCode());
    assertEquals("persistent map", expected, reference);
    assertEquals("persistent map hashCode", expected.hashCode(), reference.hashCode());
  }

  private static void assertFailedPutLeavesTransientUnchanged(final CollidableInteger[] keys,
      final CollidableInteger key, final Object value,
      final Class<? extends RuntimeException> failure) {
    final java.util.Map<CollidableInteger, Object> expected = new HashMap<>();
    final Map.Transient<CollidableInteger, Object> map = PersistentTrieMap.transientOf();
    Map.Immutable<CollidableInteger, Object> reference = PersistentTrieMap.of();

    for (CollidableInteger k : keys) {
      final String v = "value " + k.value();
      expected.put(k, v);
      map.__put(k, v);
      reference = reference.__put(k, v);
    }

    assertThrows(failure, () -> map.__put(key, value));

    assertSameEntries("transient", expected, key, value, map);

    final Map.Immutable<CollidableInteger, Object> frozen = map.freeze();
    assertSameEntries("frozen map", expected, key, value, frozen);
    assertEquals("frozen map", reference, frozen);
  }

  private static void assertSameEntries(final String label,
      final java.util.Map<CollidableInteger, Object> expected, final CollidableInteger key,
      final Object value, final Map<CollidableInteger, Object> actual) {
    assertEquals(label + " size", expected.size(), actual.size());

    final java.util.Map<Object, Object> iterated = new HashMap<>();
    int count = 0;
    for (Iterator<java.util.Map.Entry<CollidableInteger, Object>> it = actual.entryIterator();
        it.hasNext(); count++) {
      final java.util.Map.Entry<CollidableInteger, Object> entry = it.next();
      iterated.put(entry.getKey(), entry.getValue());
    }
    assertEquals(label + " iterated entries", expected, iterated);
    assertEquals(label + " iterated count", expected.size(), count);

    assertEquals(label + " get", expected.get(key), actual.get(key));
    assertEquals(label + " containsKey", expected.containsKey(key), actual.containsKey(key));
    assertEquals(label + " containsValue", expected.containsValue(value),
        actual.containsValue(value));
    assertEquals(label + " hashCode", expected.hashCode(), actual.hashCode());
  }
}
