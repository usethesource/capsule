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
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class PersistentRelaxedVectorFactoryTest {

  private static final int MAX_ARITY = 5;

  private static List<Object[]> samples() {
    final List<Object[]> samples = new ArrayList<>();
    for (int arity = 1; arity <= MAX_ARITY; arity++) {
      final Object[] distinct = new Object[arity];
      for (int i = 0; i < arity; i++) {
        distinct[i] = "e" + i;
      }
      samples.add(distinct);
      samples.add(new Object[arity]);
      for (int position = 0; position < arity; position++) {
        final Object[] withNull = distinct.clone();
        withNull[position] = null;
        samples.add(withNull);
      }
    }
    return samples;
  }

  static <K> Vector.Immutable<K> immutableOf(K[] items) {
    switch (items.length) {
      case 0:
        return Vector.Immutable.of();
      case 1:
        return Vector.Immutable.of(items[0]);
      case 2:
        return Vector.Immutable.of(items[0], items[1]);
      case 3:
        return Vector.Immutable.of(items[0], items[1], items[2]);
      case 4:
        return Vector.Immutable.of(items[0], items[1], items[2], items[3]);
      case 5:
        return Vector.Immutable.of(items[0], items[1], items[2], items[3], items[4]);
      default:
        throw new IllegalArgumentException("no factory for " + items.length + " elements");
    }
  }

  static <K> Vector.Transient<K> transientOf(K[] items) {
    switch (items.length) {
      case 0:
        return Vector.Transient.of();
      case 1:
        return Vector.Transient.of(items[0]);
      case 2:
        return Vector.Transient.of(items[0], items[1]);
      case 3:
        return Vector.Transient.of(items[0], items[1], items[2]);
      case 4:
        return Vector.Transient.of(items[0], items[1], items[2], items[3]);
      case 5:
        return Vector.Transient.of(items[0], items[1], items[2], items[3], items[4]);
      default:
        throw new IllegalArgumentException("no factory for " + items.length + " elements");
    }
  }

  private static PersistentRelaxedVector<Object> pushedBack(Object[] items) {
    Vector.Immutable<Object> vector = Vector.Immutable.of();
    for (Object item : items) {
      vector = vector.pushBack(item);
    }
    return (PersistentRelaxedVector<Object>) vector;
  }

  private static Vector.Transient<Object> transientPushedBack(Object[] items) {
    final Vector.Transient<Object> builder = Vector.Transient.of();
    for (Object item : items) {
      builder.pushBack(item);
    }
    return builder;
  }

  private static void assertTailOnly(
      String name, Object[] items, PersistentRelaxedVector<Object> vector) {
    assertEquals(name + ": head length", 0, vector.head.length);
    assertSame(name + ": root", PersistentRelaxedVector.EMPTY_NODE, vector.root);
    assertEquals(name + ": shift", 0, vector.shift);
    assertEquals(name + ": length", items.length, vector.length);
    assertEquals(name + ": tail length", items.length, vector.tail.length);
    assertEquals(name + ": tail class", Object[].class, vector.tail.getClass());
    for (int i = 0; i < items.length; i++) {
      assertSame(name + ": tail[" + i + "]", items[i], vector.tail[i]);
    }
    PersistentRelaxedVectorOccupancy.check(vector);
  }

  private static void assertSameStructure(
      String name,
      PersistentRelaxedVector<Object> expected,
      PersistentRelaxedVector<Object> actual) {
    assertEquals(name + ": head length", expected.head.length, actual.head.length);
    assertSame(name + ": root", expected.root, actual.root);
    assertEquals(name + ": shift", expected.shift, actual.shift);
    assertEquals(name + ": length", expected.length, actual.length);
    assertEquals(name + ": tail class", expected.tail.getClass(), actual.tail.getClass());
    assertEquals(name + ": tail", Arrays.asList(expected.tail), Arrays.asList(actual.tail));
    PersistentRelaxedVectorOccupancy.check(actual);
  }

  @Test
  public void factoriesBuildTheStructureOfAPushBackChain() {
    for (Object[] items : samples()) {
      final String name = Arrays.toString(items);
      final PersistentRelaxedVector<Object> chain = pushedBack(items);
      assertTailOnly(name + " pushBack chain", items, chain);

      final PersistentRelaxedVector<Object> immutable =
          (PersistentRelaxedVector<Object>) immutableOf(items);
      assertSameStructure(name + " Vector.Immutable.of", chain, immutable);

      final PersistentRelaxedVector<Object> frozen =
          (PersistentRelaxedVector<Object>) transientOf(items).freeze();
      assertSameStructure(name + " Vector.Transient.of, frozen", chain, frozen);
    }
  }

  @Test
  public void factoriesFollowListSemantics() {
    for (Object[] items : samples()) {
      final List<Object> expected = new ArrayList<>(Arrays.asList(items));
      final List<List<Object>> actuals = Arrays.asList(immutableOf(items), transientOf(items));
      for (List<Object> actual : actuals) {
        final String name = Arrays.toString(items) + " " + actual.getClass().getSimpleName();
        assertEquals(name + ": size", expected.size(), actual.size());
        assertFalse(name + ": isEmpty", actual.isEmpty());
        final Iterator<Object> iterator = actual.iterator();
        for (int i = 0; i < expected.size(); i++) {
          assertSame(name + ": get(" + i + ")", expected.get(i), actual.get(i));
          assertTrue(
              name + ": contains(" + expected.get(i) + ")", actual.contains(expected.get(i)));
          assertTrue(name + ": iterator ends before " + i, iterator.hasNext());
          assertSame(name + ": iterator at " + i, expected.get(i), iterator.next());
          assertEquals(
              name + ": indexOf(" + expected.get(i) + ")",
              expected.indexOf(expected.get(i)),
              actual.indexOf(expected.get(i)));
          assertEquals(
              name + ": lastIndexOf(" + expected.get(i) + ")",
              expected.lastIndexOf(expected.get(i)),
              actual.lastIndexOf(expected.get(i)));
        }
        assertFalse(name + ": iterator after the last element", iterator.hasNext());
        assertEquals(name + ": indexOf(absent)", -1, actual.indexOf("absent"));
        assertEquals(name + ": toString", expected.toString(), actual.toString());
      }
    }
  }

  @Test
  public void factoriesEqualPushBackChains() {
    for (Object[] items : samples()) {
      final String name = Arrays.toString(items);
      final List<Object> list = Arrays.asList(items);
      final PersistentRelaxedVector<Object> chain = pushedBack(items);
      final Map<String, List<Object>> references = new LinkedHashMap<>();
      references.put("Arrays.asList", list);
      references.put("pushBack chain", chain);
      references.put("transient pushBack chain", transientPushedBack(items));
      final Vector.Transient<Object> builder = transientOf(items);
      final Map<String, List<Object>> factories = new LinkedHashMap<>();
      factories.put("Vector.Immutable.of", immutableOf(items));
      factories.put("Vector.Transient.of", builder);
      for (Map.Entry<String, List<Object>> factory : factories.entrySet()) {
        for (Map.Entry<String, List<Object>> reference : references.entrySet()) {
          assertTrue(
              name + ": " + factory.getKey() + " equals " + reference.getKey(),
              factory.getValue().equals(reference.getValue()));
          assertTrue(
              name + ": " + reference.getKey() + " equals " + factory.getKey(),
              reference.getValue().equals(factory.getValue()));
        }
        assertEquals(
            name + ": hashCode of " + factory.getKey(),
            list.hashCode(),
            factory.getValue().hashCode());
      }
      assertTrue(
          name + ": frozen Vector.Transient.of equals the pushBack chain",
          builder.freeze().equals(chain));
    }
  }

  @Test
  public void transientFactoriesReturnWritableBuilders() {
    for (Object[] items : samples()) {
      final String name = Arrays.toString(items);
      final Vector.Transient<Object> builder = transientOf(items);
      try {
        builder.pushBack("pushed");
      } catch (IllegalStateException e) {
        throw new AssertionError(name + ": Vector.Transient.of rejects pushBack", e);
      }
      assertEquals(
          name + ": frozen after pushBack", pushedBack(items).pushBack("pushed"), builder.freeze());
    }
  }
}
