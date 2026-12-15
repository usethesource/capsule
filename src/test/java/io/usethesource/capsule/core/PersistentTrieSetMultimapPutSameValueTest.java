/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.trie.EitherSingletonOrCollection.Type.COLLECTION;
import static io.usethesource.capsule.core.trie.EitherSingletonOrCollection.Type.SINGLETON;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;

import io.usethesource.capsule.Set;
import io.usethesource.capsule.SetMultimap;
import io.usethesource.capsule.core.PersistentTrieSetMultimap.AbstractSetMultimapNode;
import io.usethesource.capsule.generators.CollidableInteger;
import org.junit.Test;

public class PersistentTrieSetMultimapPutSameValueTest {

  private static CollidableInteger key(int value) {
    return new CollidableInteger(value, value);
  }

  private static CollidableInteger collidingKey(int value) {
    return new CollidableInteger(value, 4);
  }

  private static final CollidableInteger ROOT_KEY = key(3);

  private static final CollidableInteger SUB_NODE_KEY = key(33);

  private static final CollidableInteger COLLECTION_KEY = key(2);

  private static final CollidableInteger COLLISION_KEY = collidingKey(104);

  private static final CollidableInteger COLLISION_COLLECTION_KEY = collidingKey(204);

  private static final CollidableInteger NEW_KEY = key(5);

  private static final CollidableInteger NEW_COLLIDING_KEY = collidingKey(304);

  private static final CollidableInteger[] SINGLETON_KEYS =
      {key(1), ROOT_KEY, SUB_NODE_KEY, COLLISION_KEY};

  private static final CollidableInteger[] COLLECTION_KEYS =
      {COLLECTION_KEY, COLLISION_COLLECTION_KEY};

  private static java.util.Map<CollidableInteger, java.util.Set<String>> expectedEntries() {
    final java.util.Map<CollidableInteger, java.util.Set<String>> expected = new HashMap<>();
    for (CollidableInteger k : SINGLETON_KEYS) {
      expected.put(k, new HashSet<>(Arrays.asList("value " + k.value())));
    }
    for (CollidableInteger k : COLLECTION_KEYS) {
      expected.put(k, new HashSet<>(Arrays.asList("a " + k.value(), "b " + k.value())));
    }
    return expected;
  }

  private static java.util.Map<CollidableInteger, java.util.Set<String>> expectedEntriesWith(
      final CollidableInteger key, final Set.Immutable<String> values) {
    final java.util.Map<CollidableInteger, java.util.Set<String>> expected = expectedEntries();
    expected.put(key, new HashSet<>(values));
    return expected;
  }

  private static SetMultimap.Immutable<CollidableInteger, String> multimapOf(
      final java.util.Map<CollidableInteger, java.util.Set<String>> entries) {
    SetMultimap.Immutable<CollidableInteger, String> multimap = PersistentTrieSetMultimap.of();
    for (java.util.Map.Entry<CollidableInteger, java.util.Set<String>> entry : entries.entrySet()) {
      for (String value : entry.getValue()) {
        multimap = multimap.__insert(entry.getKey(), value);
      }
    }
    return multimap;
  }

  private static Set.Immutable<String> newValues(final CollidableInteger key) {
    return Set.Immutable.of("c " + key.value(), "d " + key.value());
  }

  private static PersistentTrieSetMultimap<CollidableInteger, String> fixture() {
    SetMultimap.Immutable<CollidableInteger, String> multimap = PersistentTrieSetMultimap.of();
    for (CollidableInteger k : SINGLETON_KEYS) {
      multimap = multimap.__put(k, "value " + k.value());
    }
    for (CollidableInteger k : COLLECTION_KEYS) {
      multimap = multimap.__put(k, Set.Immutable.of("a " + k.value(), "b " + k.value()));
    }
    return (PersistentTrieSetMultimap<CollidableInteger, String>) multimap;
  }

  @Test
  public void keysLieInTheNodeKindsThatTheTestsName() {
    final AbstractSetMultimapNode<CollidableInteger, String> root = fixture().getRootNode();

    assertTrue("root key", holdsSingleton(root, ROOT_KEY));
    assertTrue("collection key", holdsCollection(root, COLLECTION_KEY));
    assertFalse("sub-node key at root", holdsSingleton(root, SUB_NODE_KEY));

    boolean inSubNode = false;
    for (int i = 0; i < root.nodeArity(); i++) {
      inSubNode |= holdsSingleton(root.getNode(i), SUB_NODE_KEY);
    }
    assertTrue("sub-node key", inSubNode);

    final AbstractSetMultimapNode<CollidableInteger, String> collisionNode =
        collisionNode(root);
    assertNotNull("collision node", collisionNode);
    assertTrue("collision key", holdsSingleton(collisionNode, COLLISION_KEY));
    assertTrue("collision collection key",
        holdsCollection(collisionNode, COLLISION_COLLECTION_KEY));
  }

  @Test
  public void newKeysLieInTheNodeKindsThatTheTestsName() {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap =
        (PersistentTrieSetMultimap<CollidableInteger, String>) fixture()
            .__put(NEW_KEY, newValues(NEW_KEY))
            .__put(NEW_COLLIDING_KEY, newValues(NEW_COLLIDING_KEY));
    final AbstractSetMultimapNode<CollidableInteger, String> root = multimap.getRootNode();

    assertTrue("new key", holdsCollection(root, NEW_KEY));
    assertTrue("new colliding key", holdsCollection(collisionNode(root), NEW_COLLIDING_KEY));
  }

  @Test
  public void sameValueAtRootReturnsSameMultimap() {
    assertSameSingletonPutReturnsSameMultimap(ROOT_KEY);
  }

  @Test
  public void sameValueInSubNodeReturnsSameMultimap() {
    assertSameSingletonPutReturnsSameMultimap(SUB_NODE_KEY);
  }

  @Test
  public void sameValueInCollisionNodeReturnsSameMultimap() {
    assertSameSingletonPutReturnsSameMultimap(COLLISION_KEY);
  }

  @Test
  public void sameValueAsSingletonSetReturnsSameMultimap() {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final String value = multimap.get(ROOT_KEY).findFirst().get();

    final SetMultimap.Immutable<CollidableInteger, String> result =
        multimap.__put(ROOT_KEY, Set.Immutable.of(value));

    assertSame(multimap, result);
    assertEntries("result", result);
  }

  @Test
  public void sameCollectionReturnsSameMultimap() {
    assertSameCollectionPutReturnsSameMultimap(COLLECTION_KEY);
  }

  @Test
  public void sameCollectionInCollisionNodeReturnsSameMultimap() {
    assertSameCollectionPutReturnsSameMultimap(COLLISION_COLLECTION_KEY);
  }

  @Test
  public void sameValueAtRootLeavesTransientUnchanged() {
    assertSameSingletonPutLeavesTransientUnchanged(ROOT_KEY);
  }

  @Test
  public void sameValueInSubNodeLeavesTransientUnchanged() {
    assertSameSingletonPutLeavesTransientUnchanged(SUB_NODE_KEY);
  }

  @Test
  public void sameValueInCollisionNodeLeavesTransientUnchanged() {
    assertSameSingletonPutLeavesTransientUnchanged(COLLISION_KEY);
  }

  @Test
  public void sameCollectionLeavesTransientUnchanged() {
    assertSameCollectionPutLeavesTransientUnchanged(COLLECTION_KEY);
  }

  @Test
  public void sameCollectionInCollisionNodeLeavesTransientUnchanged() {
    assertSameCollectionPutLeavesTransientUnchanged(COLLISION_COLLECTION_KEY);
  }

  @Test
  public void equalValueAtRootReplacesOldValue() {
    assertEqualSingletonPutReplacesOldValue(ROOT_KEY);
  }

  @Test
  public void equalValueInSubNodeReplacesOldValue() {
    assertEqualSingletonPutReplacesOldValue(SUB_NODE_KEY);
  }

  @Test
  public void equalValueInCollisionNodeReplacesOldValue() {
    assertEqualSingletonPutReplacesOldValue(COLLISION_KEY);
  }

  @Test
  public void equalCollectionReplacesOldCollection() {
    assertEqualCollectionPutReplacesOldCollection(COLLECTION_KEY);
  }

  @Test
  public void equalCollectionInCollisionNodeReplacesOldCollection() {
    assertEqualCollectionPutReplacesOldCollection(COLLISION_COLLECTION_KEY);
  }

  @Test
  public void valueOfCollectionReplacesCollection() {
    assertPutOfValueOfCollectionReplacesCollection(COLLECTION_KEY);
  }

  @Test
  public void valueOfCollectionInCollisionNodeReplacesCollection() {
    assertPutOfValueOfCollectionReplacesCollection(COLLISION_COLLECTION_KEY);
  }

  @Test
  public void repeatedCollectionPutReturnsSameMultimap() {
    assertRepeatedCollectionPutReturnsSameMultimap(COLLECTION_KEY);
  }

  @Test
  public void repeatedCollectionPutInCollisionNodeReturnsSameMultimap() {
    assertRepeatedCollectionPutReturnsSameMultimap(COLLISION_COLLECTION_KEY);
  }

  @Test
  public void repeatedCollectionPutOverValueReturnsSameMultimap() {
    assertRepeatedCollectionPutReturnsSameMultimap(ROOT_KEY);
  }

  @Test
  public void repeatedCollectionPutOverValueInCollisionNodeReturnsSameMultimap() {
    assertRepeatedCollectionPutReturnsSameMultimap(COLLISION_KEY);
  }

  @Test
  public void repeatedCollectionPutOfNewKeyReturnsSameMultimap() {
    assertRepeatedCollectionPutReturnsSameMultimap(NEW_KEY);
  }

  @Test
  public void repeatedCollectionPutOfNewKeyInCollisionNodeReturnsSameMultimap() {
    assertRepeatedCollectionPutReturnsSameMultimap(NEW_COLLIDING_KEY);
  }

  @Test
  public void collectionPutAfterInsertOfNewKeyReturnsSameMultimap() {
    assertCollectionPutAfterInsertReturnsSameMultimap(NEW_KEY);
  }

  @Test
  public void collectionPutAfterInsertOfNewKeyInCollisionNodeReturnsSameMultimap() {
    assertCollectionPutAfterInsertReturnsSameMultimap(NEW_COLLIDING_KEY);
  }

  private static void assertSameSingletonPutReturnsSameMultimap(final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final String value = multimap.get(key).findFirst().get();

    final SetMultimap.Immutable<CollidableInteger, String> result = multimap.__put(key, value);

    assertSame(multimap, result);
    assertSame("value", value, result.get(key).findFirst().get());
    assertEntries("result", result);
  }

  private static void assertSameCollectionPutReturnsSameMultimap(final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final Set.Immutable<String> values = multimap.get(key);

    final SetMultimap.Immutable<CollidableInteger, String> result = multimap.__put(key, values);

    assertSame(multimap, result);
    assertSame("values", values, result.get(key));
    assertEntries("result", result);
  }

  private static void assertRepeatedCollectionPutReturnsSameMultimap(
      final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final Set.Immutable<String> values = newValues(key);
    final java.util.Map<CollidableInteger, java.util.Set<String>> expected =
        expectedEntriesWith(key, values);

    final SetMultimap.Immutable<CollidableInteger, String> first = multimap.__put(key, values);
    assertNotSame(multimap, first);
    assertSame("values", values, first.get(key));

    final SetMultimap.Immutable<CollidableInteger, String> second = first.__put(key, values);
    assertSame(first, second);
    assertEntries("result", expected, second);
    assertEntries("old multimap", multimap);

    final SetMultimap.Transient<CollidableInteger, String> transientMultimap =
        multimap.asTransient();
    assertTrue("modified", transientMultimap.__put(key, values));
    assertSame("values in transient", values, transientMultimap.get(key));
    assertFalse("modified by repeated put", transientMultimap.__put(key, values));
    assertEntries("transient", expected, transientMultimap);
  }

  private static void assertCollectionPutAfterInsertReturnsSameMultimap(
      final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final Set.Immutable<String> values = newValues(key);
    final java.util.Map<CollidableInteger, java.util.Set<String>> expected =
        expectedEntriesWith(key, values);

    final SetMultimap.Immutable<CollidableInteger, String> inserted =
        multimap.__insert(key, values);
    assertNotSame(multimap, inserted);
    assertSame("values", values, inserted.get(key));

    assertSame(inserted, inserted.__put(key, values));
    assertEntries("result", expected, inserted);

    final SetMultimap.Transient<CollidableInteger, String> transientMultimap =
        multimap.asTransient();
    assertTrue("modified", transientMultimap.__insert(key, values));
    assertSame("values in transient", values, transientMultimap.get(key));
    assertFalse("modified by put", transientMultimap.__put(key, values));
    assertEntries("transient", expected, transientMultimap);
  }

  private static void assertSameSingletonPutLeavesTransientUnchanged(
      final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final SetMultimap.Transient<CollidableInteger, String> transientMultimap =
        multimap.asTransient();
    final String value = transientMultimap.get(key).findFirst().get();

    assertFalse("modified", transientMultimap.__put(key, value));
    assertSame("value", value, transientMultimap.get(key).findFirst().get());
    assertEntries("transient", transientMultimap);
    assertFrozenRootNodeIsUnchanged(multimap, transientMultimap);
  }

  private static void assertSameCollectionPutLeavesTransientUnchanged(
      final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final SetMultimap.Transient<CollidableInteger, String> transientMultimap =
        multimap.asTransient();
    final Set.Immutable<String> values = transientMultimap.get(key);

    assertFalse("modified", transientMultimap.__put(key, values));
    assertSame("values", values, transientMultimap.get(key));
    assertEntries("transient", transientMultimap);
    assertFrozenRootNodeIsUnchanged(multimap, transientMultimap);
  }

  private static void assertEqualSingletonPutReplacesOldValue(final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final String oldValue = multimap.get(key).findFirst().get();
    final String newValue = new String(oldValue);
    assertNotSame("distinct value", oldValue, newValue);

    final SetMultimap.Immutable<CollidableInteger, String> result =
        multimap.__put(key, newValue);

    assertNotSame(multimap, result);
    assertSame("new value", newValue, result.get(key).findFirst().get());
    assertSame("old multimap value", oldValue, multimap.get(key).findFirst().get());
    assertEntries("result", result);
    assertEntries("old multimap", multimap);

    final SetMultimap.Transient<CollidableInteger, String> transientMultimap =
        multimap.asTransient();
    assertTrue("modified", transientMultimap.__put(key, newValue));
    assertSame("new value in transient", newValue,
        transientMultimap.get(key).findFirst().get());
    assertEntries("transient", transientMultimap);
  }

  private static void assertEqualCollectionPutReplacesOldCollection(
      final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final Set.Immutable<String> oldValues = multimap.get(key);
    // Built from the members alone, since Set.Immutable.of().__insertAll(oldValues) can return
    // oldValues itself.
    final Set.Immutable<String> newValues = PersistentTrieSet.of(oldValues.toArray(new String[0]));
    assertEquals("equal collection", oldValues, newValues);
    assertNotSame("distinct collection", oldValues, newValues);

    final SetMultimap.Immutable<CollidableInteger, String> result =
        multimap.__put(key, newValues);

    assertNotSame(multimap, result);
    assertSame("new values", newValues, result.get(key));
    assertSame("old multimap values", oldValues, multimap.get(key));
    assertEntries("result", result);
    assertEntries("old multimap", multimap);

    final SetMultimap.Transient<CollidableInteger, String> transientMultimap =
        multimap.asTransient();
    assertTrue("modified", transientMultimap.__put(key, newValues));
    assertSame("new values in transient", newValues, transientMultimap.get(key));
    assertEntries("transient", transientMultimap);
  }

  private static void assertPutOfValueOfCollectionReplacesCollection(
      final CollidableInteger key) {
    final PersistentTrieSetMultimap<CollidableInteger, String> multimap = fixture();
    final String value = multimap.get(key).findFirst().get();
    final java.util.Map<CollidableInteger, java.util.Set<String>> expected =
        expectedEntriesWith(key, Set.Immutable.of(value));

    final SetMultimap.Immutable<CollidableInteger, String> result = multimap.__put(key, value);

    assertNotSame(multimap, result);
    assertSame("value", value, result.get(key).findFirst().get());
    assertEntries("result", expected, result);
    assertEntries("old multimap", multimap);

    final SetMultimap.Transient<CollidableInteger, String> transientMultimap =
        multimap.asTransient();
    assertTrue("modified", transientMultimap.__put(key, value));
    assertSame("value in transient", value, transientMultimap.get(key).findFirst().get());
    assertEntries("transient", expected, transientMultimap);
  }

  private static void assertFrozenRootNodeIsUnchanged(
      final PersistentTrieSetMultimap<CollidableInteger, String> multimap,
      final SetMultimap.Transient<CollidableInteger, String> transientMultimap) {
    final PersistentTrieSetMultimap<CollidableInteger, String> frozen =
        (PersistentTrieSetMultimap<CollidableInteger, String>) transientMultimap.freeze();
    assertTrue("root node", multimap.getRootNode() == frozen.getRootNode());
    assertEntries("frozen multimap", frozen);
  }

  private static AbstractSetMultimapNode<CollidableInteger, String> collisionNode(
      final AbstractSetMultimapNode<CollidableInteger, String> node) {
    if (node.getClass().getSimpleName().equals("HashCollisionNode")) {
      return node;
    }
    for (int i = 0; i < node.nodeArity(); i++) {
      final AbstractSetMultimapNode<CollidableInteger, String> found =
          collisionNode(node.getNode(i));
      if (found != null) {
        return found;
      }
    }
    return null;
  }

  private static boolean holdsSingleton(
      final AbstractSetMultimapNode<CollidableInteger, String> node,
      final CollidableInteger key) {
    for (int i = 0; i < node.payloadArity(SINGLETON); i++) {
      if (node.getSingletonKey(i).equals(key)) {
        return true;
      }
    }
    return false;
  }

  private static boolean holdsCollection(
      final AbstractSetMultimapNode<CollidableInteger, String> node,
      final CollidableInteger key) {
    for (int i = 0; i < node.payloadArity(COLLECTION); i++) {
      if (node.getCollectionKey(i).equals(key)) {
        return true;
      }
    }
    return false;
  }

  private static void assertEntries(final String label,
      final SetMultimap<CollidableInteger, String> actual) {
    assertEntries(label, expectedEntries(), fixture(), actual);
  }

  private static void assertEntries(final String label,
      final java.util.Map<CollidableInteger, java.util.Set<String>> expected,
      final SetMultimap<CollidableInteger, String> actual) {
    assertEntries(label, expected, multimapOf(expected), actual);
  }

  private static void assertEntries(final String label,
      final java.util.Map<CollidableInteger, java.util.Set<String>> expected,
      final SetMultimap.Immutable<CollidableInteger, String> reference,
      final SetMultimap<CollidableInteger, String> actual) {
    int expectedSize = 0;
    for (java.util.Set<String> values : expected.values()) {
      expectedSize += values.size();
    }
    assertEquals(label + " size", expectedSize, actual.size());
    assertEquals(label + " key set", expected.keySet(), actual.keySet());

    final java.util.Map<CollidableInteger, java.util.Set<String>> iterated = new HashMap<>();
    for (Iterator<java.util.Map.Entry<CollidableInteger, String>> it = actual.entryIterator();
        it.hasNext(); ) {
      final java.util.Map.Entry<CollidableInteger, String> entry = it.next();
      iterated.computeIfAbsent(entry.getKey(), k -> new HashSet<>()).add(entry.getValue());
    }
    assertEquals(label + " iterated entries", expected, iterated);

    for (CollidableInteger k : expected.keySet()) {
      assertEquals(label + " get " + k, expected.get(k), actual.get(k));
    }

    assertEquals(label + " equals", reference, actual);
    assertEquals(label + " equals", actual, reference);
    assertEquals(label + " hashCode", reference.hashCode(), actual.hashCode());
  }
}
