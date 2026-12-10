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

import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.core.PersistentTrieMap.AbstractMapNode;
import io.usethesource.capsule.generators.CollidableInteger;
import org.junit.Test;

public class PersistentTrieMapPutSameValueTest {

  private static CollidableInteger key(int value) {
    return new CollidableInteger(value, value);
  }

  private static CollidableInteger collidingKey(int value) {
    return new CollidableInteger(value, 4);
  }

  private static final CollidableInteger ROOT_KEY = key(2);

  private static final CollidableInteger SUB_NODE_KEY = key(33);

  private static final CollidableInteger COLLISION_KEY = collidingKey(104);

  private static final CollidableInteger[] KEYS =
      {key(1), ROOT_KEY, SUB_NODE_KEY, COLLISION_KEY, collidingKey(204)};

  private static java.util.Map<CollidableInteger, Object> expectedEntries() {
    final java.util.Map<CollidableInteger, Object> expected = new HashMap<>();
    for (CollidableInteger k : KEYS) {
      expected.put(k, "value " + k.value());
    }
    return expected;
  }

  private static PersistentTrieMap<CollidableInteger, Object> fixture() {
    Map.Immutable<CollidableInteger, Object> map = PersistentTrieMap.of();
    for (java.util.Map.Entry<CollidableInteger, Object> entry : expectedEntries().entrySet()) {
      map = map.__put(entry.getKey(), entry.getValue());
    }
    return (PersistentTrieMap<CollidableInteger, Object>) map;
  }

  @Test
  public void keysLieInTheNodeKindsThatTheTestsName() {
    final AbstractMapNode<CollidableInteger, Object> root = fixture().getRootNode();

    assertTrue("root key", root == nodeHolding(root, ROOT_KEY));
    assertEquals("root key", "BitmapIndexedMapNode", root.getClass().getSimpleName());

    final AbstractMapNode<CollidableInteger, Object> subNode = nodeHolding(root, SUB_NODE_KEY);
    assertTrue("sub-node key", root != subNode);
    assertEquals("sub-node key", "BitmapIndexedMapNode", subNode.getClass().getSimpleName());

    assertEquals("collision key", "HashCollisionMapNode",
        nodeHolding(root, COLLISION_KEY).getClass().getSimpleName());
  }

  @Test
  public void sameValueInRootNodeReturnsSameMap() {
    assertSameValuePutReturnsSameMap(ROOT_KEY);
  }

  @Test
  public void sameValueInSubNodeReturnsSameMap() {
    assertSameValuePutReturnsSameMap(SUB_NODE_KEY);
  }

  @Test
  public void sameValueInCollisionNodeReturnsSameMap() {
    assertSameValuePutReturnsSameMap(COLLISION_KEY);
  }

  @Test
  public void equalValueInRootNodeReplacesOldValue() {
    assertEqualValuePutReplacesOldValue(ROOT_KEY);
  }

  @Test
  public void equalValueInSubNodeReplacesOldValue() {
    assertEqualValuePutReplacesOldValue(SUB_NODE_KEY);
  }

  @Test
  public void equalValueInCollisionNodeReturnsSameMap() {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Object oldValue = map.get(COLLISION_KEY);
    final Object newValue = equalButDistinct(oldValue);

    final Map.Immutable<CollidableInteger, Object> result = map.__put(COLLISION_KEY, newValue);

    assertSame(map, result);
    assertSame("old value", oldValue, result.get(COLLISION_KEY));
    assertEntries("result", expectedEntries(), result);
  }

  @Test
  public void sameValueInRootNodeLeavesTransientUnchanged() {
    assertSameValuePutLeavesTransientUnchanged(ROOT_KEY);
  }

  @Test
  public void sameValueInSubNodeLeavesTransientUnchanged() {
    assertSameValuePutLeavesTransientUnchanged(SUB_NODE_KEY);
  }

  @Test
  public void sameValueInCollisionNodeLeavesTransientUnchanged() {
    assertSameValuePutLeavesTransientUnchanged(COLLISION_KEY);
  }

  @Test
  public void equalValueInRootNodeReplacesOldValueInTransient() {
    assertEqualValuePutReplacesOldValueInTransient(ROOT_KEY);
  }

  @Test
  public void equalValueInSubNodeReplacesOldValueInTransient() {
    assertEqualValuePutReplacesOldValueInTransient(SUB_NODE_KEY);
  }

  @Test
  public void equalValueInCollisionNodeLeavesTransientUnchanged() {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Map.Transient<CollidableInteger, Object> transientMap = map.asTransient();
    final Object oldValue = transientMap.get(COLLISION_KEY);
    final Object newValue = equalButDistinct(oldValue);

    assertEquals("previous value", oldValue, transientMap.__put(COLLISION_KEY, newValue));
    assertSame("old value", oldValue, transientMap.get(COLLISION_KEY));
    assertEntries("transient", expectedEntries(), transientMap);
    assertFrozenRootNodeIsUnchanged(map, transientMap);
  }

  @Test
  public void putAllOfSameValuesReturnsSameMap() {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();

    assertSame("same values", map, map.__putAll(currentEntries(map)));
    assertSame("no entries", map, map.__putAll(Collections.emptyMap()));
    assertEntries("map", expectedEntries(), map);
  }

  @Test
  public void putAllOfSameValuesLeavesTransientUnchanged() {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Map.Transient<CollidableInteger, Object> transientMap = map.asTransient();

    assertFalse("modified", transientMap.__putAll(currentEntries(map)));
    assertEntries("transient", expectedEntries(), transientMap);
    assertFrozenRootNodeIsUnchanged(map, transientMap);
  }

  @Test
  public void putAllWithEqualValueInRootNodeReplacesOldValue() {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Object oldValue = map.get(ROOT_KEY);
    final Object newValue = equalButDistinct(oldValue);
    final java.util.Map<CollidableInteger, Object> entries = currentEntries(map);
    entries.put(ROOT_KEY, newValue);

    final Map.Immutable<CollidableInteger, Object> result = map.__putAll(entries);
    assertNotSame(map, result);
    assertSame("new value", newValue, result.get(ROOT_KEY));
    assertSame("old map value", oldValue, map.get(ROOT_KEY));
    assertEntries("result", expectedEntries(), result);
    assertEntries("old map", expectedEntries(), map);

    final Map.Transient<CollidableInteger, Object> transientMap = map.asTransient();
    assertTrue("modified", transientMap.__putAll(entries));
    assertSame("new value in transient", newValue, transientMap.get(ROOT_KEY));
    assertEntries("transient", expectedEntries(), transientMap);
  }

  @Test
  public void putAllWithEqualValueInCollisionNodeReturnsSameMap() {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Object oldValue = map.get(COLLISION_KEY);
    final java.util.Map<CollidableInteger, Object> entries = currentEntries(map);
    entries.put(COLLISION_KEY, equalButDistinct(oldValue));

    final Map.Immutable<CollidableInteger, Object> result = map.__putAll(entries);
    assertSame(map, result);
    assertSame("old value", oldValue, result.get(COLLISION_KEY));
    assertEntries("result", expectedEntries(), result);

    final Map.Transient<CollidableInteger, Object> transientMap = map.asTransient();
    assertFalse("modified", transientMap.__putAll(entries));
    assertSame("old value in transient", oldValue, transientMap.get(COLLISION_KEY));
    assertEntries("transient", expectedEntries(), transientMap);
    assertFrozenRootNodeIsUnchanged(map, transientMap);
  }

  private static void assertSameValuePutReturnsSameMap(final CollidableInteger key) {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Object value = map.get(key);

    final Map.Immutable<CollidableInteger, Object> result = map.__put(key, value);

    assertSame(map, result);
    assertSame("value", value, result.get(key));
    assertEntries("result", expectedEntries(), result);
  }

  private static void assertEqualValuePutReplacesOldValue(final CollidableInteger key) {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Object oldValue = map.get(key);
    final Object newValue = equalButDistinct(oldValue);

    final Map.Immutable<CollidableInteger, Object> result = map.__put(key, newValue);

    assertNotSame(map, result);
    assertSame("new value", newValue, result.get(key));
    assertSame("old map value", oldValue, map.get(key));
    assertEntries("result", expectedEntries(), result);
    assertEntries("old map", expectedEntries(), map);
  }

  private static void assertSameValuePutLeavesTransientUnchanged(final CollidableInteger key) {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Map.Transient<CollidableInteger, Object> transientMap = map.asTransient();
    final Object value = transientMap.get(key);

    assertSame("previous value", value, transientMap.__put(key, value));
    assertSame("value", value, transientMap.get(key));
    assertEntries("transient", expectedEntries(), transientMap);
    assertFrozenRootNodeIsUnchanged(map, transientMap);
  }

  private static void assertEqualValuePutReplacesOldValueInTransient(
      final CollidableInteger key) {
    final PersistentTrieMap<CollidableInteger, Object> map = fixture();
    final Map.Transient<CollidableInteger, Object> transientMap = map.asTransient();
    final Object oldValue = transientMap.get(key);
    final Object newValue = equalButDistinct(oldValue);

    assertSame("previous value", oldValue, transientMap.__put(key, newValue));
    assertSame("new value", newValue, transientMap.get(key));
    assertEntries("transient", expectedEntries(), transientMap);

    final Map.Immutable<CollidableInteger, Object> frozen = transientMap.freeze();
    assertSame("new value in frozen map", newValue, frozen.get(key));
    assertSame("old map value", oldValue, map.get(key));
    assertEntries("frozen map", expectedEntries(), frozen);
    assertEntries("old map", expectedEntries(), map);
  }

  private static void assertFrozenRootNodeIsUnchanged(
      final PersistentTrieMap<CollidableInteger, Object> map,
      final Map.Transient<CollidableInteger, Object> transientMap) {
    final PersistentTrieMap<CollidableInteger, Object> frozen =
        (PersistentTrieMap<CollidableInteger, Object>) transientMap.freeze();
    assertTrue("root node", map.getRootNode() == frozen.getRootNode());
    assertEntries("frozen map", expectedEntries(), frozen);
  }

  private static Object equalButDistinct(final Object value) {
    final Object copy = new String((String) value);
    assertEquals(value, copy);
    assertNotSame(value, copy);
    return copy;
  }

  private static java.util.Map<CollidableInteger, Object> currentEntries(
      final Map<CollidableInteger, Object> map) {
    final java.util.Map<CollidableInteger, Object> entries = new HashMap<>();
    for (CollidableInteger k : KEYS) {
      entries.put(k, map.get(k));
    }
    return entries;
  }

  private static AbstractMapNode<CollidableInteger, Object> nodeHolding(
      final AbstractMapNode<CollidableInteger, Object> node, final CollidableInteger key) {
    for (int i = 0; i < node.payloadArity(); i++) {
      if (node.getKey(i).equals(key)) {
        return node;
      }
    }
    for (int i = 0; i < node.nodeArity(); i++) {
      final AbstractMapNode<CollidableInteger, Object> found = nodeHolding(node.getNode(i), key);
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static void assertEntries(final String label,
      final java.util.Map<CollidableInteger, Object> expected,
      final Map<CollidableInteger, Object> actual) {
    assertEquals(label + " size", expected.size(), actual.size());
    assertEquals(label + " hashCode", expected.hashCode(), actual.hashCode());
    assertEquals(label + " equals", expected, actual);
    assertEquals(label + " equals", actual, expected);
    assertEquals(label + " equals fixture", fixture(), actual);

    final java.util.Map<Object, Object> iterated = new HashMap<>();
    for (Iterator<java.util.Map.Entry<CollidableInteger, Object>> it = actual.entryIterator();
        it.hasNext(); ) {
      final java.util.Map.Entry<CollidableInteger, Object> entry = it.next();
      iterated.put(entry.getKey(), entry.getValue());
    }
    assertEquals(label + " iterated entries", expected, iterated);

    for (CollidableInteger k : KEYS) {
      assertEquals(label + " get " + k, expected.get(k), actual.get(k));
    }
  }
}
