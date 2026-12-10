/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;

import io.usethesource.capsule.Set;
import io.usethesource.capsule.generators.CollidableInteger;
import org.junit.Test;

public class PersistentTrieSetBulkEditTest {

  private static CollidableInteger key(int value) {
    return new CollidableInteger(value, value);
  }

  private static CollidableInteger collidingKey(int value) {
    return new CollidableInteger(value, 4);
  }

  private static final CollidableInteger[] KEYS =
      {key(1), key(2), key(33), collidingKey(104), collidingKey(204)};

  private static final CollidableInteger NEW_KEY = key(5);

  private static final CollidableInteger NEW_COLLIDING_KEY = collidingKey(304);

  private static final CollidableInteger[] CANDIDATES =
      {KEYS[0], KEYS[1], KEYS[2], KEYS[3], KEYS[4], NEW_KEY, NEW_COLLIDING_KEY};

  private static java.util.Set<CollidableInteger> expectedElements() {
    return new HashSet<>(Arrays.asList(KEYS));
  }

  private static Set.Immutable<CollidableInteger> fixture() {
    Set.Immutable<CollidableInteger> set = PersistentTrieSet.of();
    for (CollidableInteger k : KEYS) {
      set = set.__insert(k);
    }
    return set;
  }

  private static java.util.Set<CollidableInteger> equalButDistinctElements() {
    final java.util.Set<CollidableInteger> copies = new HashSet<>();
    for (CollidableInteger k : KEYS) {
      final CollidableInteger copy = new CollidableInteger(k.value(), k.hashCode());
      assertEquals(k, copy);
      assertNotSame(k, copy);
      copies.add(copy);
    }
    return copies;
  }

  @Test
  public void fixtureHoldsCollidingKeys() {
    final Set.Immutable<CollidableInteger> set = fixture();

    assertEquals("colliding hash", KEYS[3].hashCode(), KEYS[4].hashCode());
    assertElements("fixture", expectedElements(), set);
  }

  @Test
  public void insertAllOfPresentElementsReturnsSameSet() {
    final Set.Immutable<CollidableInteger> set = fixture();
    final java.util.Set<CollidableInteger> subset = new HashSet<>(Arrays.asList(KEYS[0], KEYS[3]));

    assertSame("no elements", set, set.__insertAll(Collections.emptySet()));
    assertSame("subset", set, set.__insertAll(subset));
    assertSame("itself", set, set.__insertAll(set));
    assertSame("equal elements", set, set.__insertAll(equalButDistinctElements()));
    assertElements("set", expectedElements(), set);
  }

  @Test
  public void insertAllIntoEmptySetOfNoElementsReturnsSameSet() {
    final Set.Immutable<CollidableInteger> empty = PersistentTrieSet.of();

    assertSame(empty, empty.__insertAll(Collections.emptySet()));
  }

  @Test
  public void insertAllWithNewElementReturnsNewSet() {
    assertInsertAllWithNewElementReturnsNewSet(NEW_KEY);
  }

  @Test
  public void insertAllWithNewCollidingElementReturnsNewSet() {
    assertInsertAllWithNewElementReturnsNewSet(NEW_COLLIDING_KEY);
  }

  private static void assertInsertAllWithNewElementReturnsNewSet(final CollidableInteger key) {
    final Set.Immutable<CollidableInteger> set = fixture();
    final java.util.Set<CollidableInteger> elements = expectedElements();
    elements.add(key);

    final Set.Immutable<CollidableInteger> result = set.__insertAll(elements);

    assertNotSame(set, result);
    assertElements("result", elements, result);
    assertElements("old set", expectedElements(), set);
  }

  private static void assertElements(final String label,
      final java.util.Set<CollidableInteger> expected, final Set<CollidableInteger> actual) {
    assertEquals(label + " size", expected.size(), actual.size());
    assertEquals(label + " hashCode", expected.hashCode(), actual.hashCode());
    assertEquals(label + " equals", expected, actual);
    assertEquals(label + " equals", actual, expected);

    final java.util.Set<CollidableInteger> iterated = new HashSet<>();
    for (Iterator<CollidableInteger> it = actual.iterator(); it.hasNext(); ) {
      assertTrue(label + " distinct", iterated.add(it.next()));
    }
    assertEquals(label + " iterated elements", expected, iterated);

    for (CollidableInteger k : CANDIDATES) {
      assertEquals(label + " contains " + k, expected.contains(k), actual.contains(k));
    }
  }
}
