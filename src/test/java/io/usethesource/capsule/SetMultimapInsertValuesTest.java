/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import java.util.AbstractMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;

import io.usethesource.capsule.core.PersistentBidirectionalTrieSetMultimap;
import io.usethesource.capsule.core.PersistentTrieSetMultimap;
import io.usethesource.capsule.generators.CollidableInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

import static org.junit.Assert.assertEquals;

@RunWith(Parameterized.class)
public class SetMultimapInsertValuesTest {

  private static final CollidableInteger K1 = new CollidableInteger(1, 1);
  private static final CollidableInteger K2 = new CollidableInteger(2, 2);
  private static final CollidableInteger K33 = new CollidableInteger(33, 33);
  private static final CollidableInteger C1 = new CollidableInteger(-1, 7);
  private static final CollidableInteger C2 = new CollidableInteger(-2, 7);
  private static final CollidableInteger C3 = new CollidableInteger(-3, 7);

  enum Mode {
    PERSISTENT, TRANSIENT
  }

  @Parameters(name = "{0} {1}")
  public static Object[][] emptyMultimaps() {
    return new Object[][] {
        {"PersistentTrieSetMultimap", Mode.PERSISTENT, PersistentTrieSetMultimap.of()},
        {"PersistentTrieSetMultimap", Mode.TRANSIENT, PersistentTrieSetMultimap.of()},
        {"PersistentBidirectionalTrieSetMultimap", Mode.PERSISTENT,
            PersistentBidirectionalTrieSetMultimap.of()},
        {"PersistentBidirectionalTrieSetMultimap", Mode.TRANSIENT,
            PersistentBidirectionalTrieSetMultimap.of()}};
  }

  @Parameter(0)
  public String name;

  @Parameter(1)
  public Mode mode;

  @Parameter(2)
  public SetMultimap.Immutable<CollidableInteger, String> empty;

  @Test
  public void insertForAbsentKey() {
    assertInsertMatchesSingleValueInserts(multimap(), K1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(K2, "x"), K1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(K2, "x", K2, "y"), K1, values("a", "b", "c"));
  }

  @Test
  public void insertForKeyWithOneValue() {
    assertInsertMatchesSingleValueInserts(multimap(K1, "c"), K1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c"), K1, values("a", "b", "d", "e"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K2, "x"), K1, values("a", "b"));
  }

  @Test
  public void insertForKeyWithOneValueThatTheSetContains() {
    assertInsertMatchesSingleValueInserts(multimap(K1, "c"), K1, values("a", "c"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c"), K1, values("a", "b", "c"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K2, "x"), K1, values("c", "x"));
  }

  @Test
  public void insertForKeyWithSeveralValues() {
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d"), K1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d", K2, "x"), K1, values("a", "b", "e"));
  }

  @Test
  public void insertForKeyWithSeveralValuesThatOverlapTheSet() {
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d"), K1, values("a", "c"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d", K1, "e"), K1, values("a", "c", "d"));
  }

  @Test
  public void insertForKeyWithSeveralValuesThatContainTheSet() {
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d"), K1, values("c", "d"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d", K1, "e"), K1, values("c", "d"));
  }

  @Test
  public void insertOfEmptySet() {
    assertInsertMatchesSingleValueInserts(multimap(), K1, values());
    assertInsertMatchesSingleValueInserts(multimap(K1, "c"), K1, values());
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d"), K1, values());
  }

  @Test
  public void insertOfSingletonSet() {
    assertInsertMatchesSingleValueInserts(multimap(K1, "c"), K1, values("a"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c"), K1, values("c"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K1, "d"), K1, values("c"));
  }

  @Test
  public void insertForKeysWithEqualHashCodes() {
    assertInsertMatchesSingleValueInserts(multimap(C1, "c", C2, "x"), C3, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(C1, "c", C2, "x"), C1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(C1, "c", C2, "x"), C1, values("a", "c"));
    assertInsertMatchesSingleValueInserts(multimap(C1, "c", C1, "d", C2, "x"), C1, values("a", "c"));
    assertInsertMatchesSingleValueInserts(multimap(C1, "c", C1, "d", C2, "x"), C1, values("c", "d"));
  }

  @Test
  public void insertForKeysWithACommonHashCodePrefix() {
    assertInsertMatchesSingleValueInserts(multimap(K33, "x"), K1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(K33, "x", K33, "y"), K1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K33, "x"), K1, values("a", "b"));
    assertInsertMatchesSingleValueInserts(multimap(K1, "c", K33, "x"), K1, values("a", "c"));
  }

  private void assertInsertMatchesSingleValueInserts(
      SetMultimap.Immutable<CollidableInteger, String> initial, CollidableInteger key,
      Set.Immutable<String> values) {
    SetMultimap.Immutable<CollidableInteger, String> expected = initial;
    for (String value : values) {
      expected = expected.__insert(key, value);
    }

    String scenario = name + " " + mode + " " + initial + " + " + key + " " + values;

    switch (mode) {
      case PERSISTENT:
        assertSameContent(scenario, expected, initial.__insert(key, values), key);
        break;
      case TRANSIENT:
        SetMultimap.Transient<CollidableInteger, String> builder = initial.asTransient();
        builder.__insert(key, values);
        assertSameContent(scenario, expected, builder, key);
        assertSameContent(scenario + " frozen", expected, builder.freeze(), key);
        break;
    }
  }

  private static void assertSameContent(String scenario,
      SetMultimap.Immutable<CollidableInteger, String> expected,
      SetMultimap<CollidableInteger, String> actual, CollidableInteger key) {
    assertEquals(scenario, expected.containsKey(key), actual.containsKey(key));
    assertEquals(scenario, expected.get(key), actual.get(key));
    assertSameEntries(scenario, expected, actual);

    if (actual instanceof BinaryRelation.Immutable) {
      assertSameEntries(scenario + " (inverse)",
          ((BinaryRelation.Immutable<CollidableInteger, String>) expected).inverse(),
          ((BinaryRelation.Immutable<CollidableInteger, String>) actual).inverse());
    }
  }

  private static <K, V> void assertSameEntries(String scenario, SetMultimap<K, V> expected,
      SetMultimap<K, V> actual) {
    java.util.Set<Map.Entry<K, V>> expectedEntries = entries(expected);
    java.util.Set<K> expectedKeys = new HashSet<>();
    expectedEntries.forEach(entry -> expectedKeys.add(entry.getKey()));

    assertEquals(scenario, expectedEntries, entries(actual));
    assertEquals(scenario, expectedEntries.size(), expected.size());
    assertEquals(scenario, expectedEntries.size(), actual.size());
    assertEquals(scenario, expectedKeys.size(), actual.sizeDistinct());
    assertEquals(scenario, expected.hashCode(), actual.hashCode());
    assertEquals(scenario, expected, actual);
    assertEquals(scenario, actual, expected);
  }

  private static <K, V> java.util.Set<Map.Entry<K, V>> entries(SetMultimap<K, V> multimap) {
    java.util.Set<Map.Entry<K, V>> entries = new HashSet<>();
    for (Iterator<Map.Entry<K, V>> it = multimap.entryIterator(); it.hasNext(); ) {
      Map.Entry<K, V> entry = it.next();
      entries.add(new AbstractMap.SimpleImmutableEntry<>(entry.getKey(), entry.getValue()));
    }
    return entries;
  }

  private SetMultimap.Immutable<CollidableInteger, String> multimap(Object... keysAndValues) {
    SetMultimap.Immutable<CollidableInteger, String> result = empty;
    for (int i = 0; i < keysAndValues.length; i += 2) {
      result = result.__insert((CollidableInteger) keysAndValues[i], (String) keysAndValues[i + 1]);
    }
    return result;
  }

  private static Set.Immutable<String> values(String... values) {
    Set.Immutable<String> result = Set.Immutable.of();
    for (String value : values) {
      result = result.__insert(value);
    }
    return result;
  }

}
