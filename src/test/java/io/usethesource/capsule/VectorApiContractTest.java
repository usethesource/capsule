/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.Test;

public class VectorApiContractTest {

  private static final class CountedValue {
    final int value;
    int comparisons;

    CountedValue(int value) {
      this.value = value;
    }

    @Override
    public int hashCode() {
      return value;
    }

    @Override
    public boolean equals(Object other) {
      comparisons++;
      return other instanceof CountedValue && value == ((CountedValue) other).value;
    }
  }

  private static Object nest(Object leaf, int width) {
    for (int level = 0; level < 12; level++) {
      Vector.Immutable<Object> layer = Vector.Immutable.of(leaf);
      for (int i = 1; i < width; i++) {
        layer = layer.pushBack(null);
      }
      leaf = layer;
    }
    return leaf;
  }

  @Test
  public void nestedEqualityComparesEachLeafPairOnce() {
    for (int width : new int[] {1, 65}) { // A singleton tail, then independently built roots.
      for (int otherValue : new int[] {0, 1}) {
        CountedValue leaf = new CountedValue(0);
        Object left = nest(leaf, width);
        Object right = nest(new CountedValue(otherValue), width);
        assertEquals(otherValue == 0, left.equals(right));
        assertEquals(1, leaf.comparisons);
      }
    }
  }

  @Test
  public void equalityIgnoresHeadTreeAndTailPartitioning() {
    for (int size : new int[] {3, 100}) {
      List<Integer> expected = new ArrayList<>();
      Vector.Immutable<Integer> appended = Vector.Immutable.of();
      Vector.Immutable<Integer> prepended = Vector.Immutable.of();
      for (int i = 0; i < size; i++) {
        expected.add(i == 1 ? null : i);
        appended = appended.pushBack(expected.get(i));
      }
      for (int i = size - 1; i >= 0; i--) {
        prepended = prepended.pushFront(expected.get(i));
      }
      assertEquals(appended, prepended);
      assertEquals(prepended, appended);
      assertEquals(expected, prepended);
      assertEquals(prepended, expected);
      assertEquals(expected.hashCode(), prepended.hashCode());
      for (int i : new int[] {0, size / 2, size - 1}) {
        Vector.Immutable<Integer> changed = prepended.update(i, -1);
        assertNotEquals(appended, changed);
        assertNotEquals(changed, appended);
        assertNotEquals(prepended, changed);
      }
    }
  }

  @Test
  public void subListRejectsInvalidRangesOnBothVariants() {
    for (List<Integer> list : Arrays.asList(Vector.Immutable.of(1), Vector.Transient.of(1))) {
      assertThrows(IndexOutOfBoundsException.class, () -> list.subList(1, 0));
      assertThrows(IndexOutOfBoundsException.class, () -> list.subList(-1, 0));
      assertThrows(IndexOutOfBoundsException.class, () -> list.subList(0, 2));
      assertTrue(list.subList(1, 1).isEmpty());
    }
  }

  @Test
  public void equalityCallsEqualsOnTheElementsOfTheReceiver() {
    for (int size : new int[] {3, 100, 2000}) {
      Vector.Immutable<Object> dates = Vector.Immutable.of();
      Vector.Immutable<Object> stamps = Vector.Immutable.of();
      for (int i = 0; i < size; i++) {
        dates = dates.pushBack(new Date(i));
      }
      for (int i = size - 1; i >= 0; i--) {
        stamps = stamps.pushFront(new Timestamp(i));
      }
      final List<Object> dateList = new ArrayList<>(dates);
      final List<Object> stampList = new ArrayList<>(stamps);
      assertTrue(dateList.equals(stampList));
      assertFalse(stampList.equals(dateList));
      for (List<Object> left : Arrays.asList(dates, dates.asTransient())) {
        for (List<Object> right : Arrays.asList(stamps, stamps.asTransient())) {
          assertTrue("dates equal timestamps, size " + size, left.equals(right));
          assertFalse("timestamps differ from dates, size " + size, right.equals(left));
        }
      }
    }
  }

  @Test
  public void searchesWithTimestampProbeMatchList() {
    checkSearchesAgainstList(new Date(0), new Timestamp(0));
  }

  @Test
  public void searchesWithDateProbeMatchList() {
    checkSearchesAgainstList(new Timestamp(0), new Date(0));
  }

  private static void checkSearchesAgainstList(Date stored, Date probe) {
    // At size 68 the first 64 elements are in the tree and the last four are in the tail.
    for (int first : new int[] {3, 65}) {
      List<Date> oracle = new ArrayList<>(Collections.nCopies(68, null));
      oracle.set(first, stored);
      oracle.set(first + 1, stored);
      Vector.Immutable<Date> vector = Vector.Immutable.of();
      for (Date value : oracle) {
        vector = vector.pushBack(value);
      }
      for (Vector<Date> actual : Arrays.asList(vector, vector.asTransient())) {
        assertEquals(oracle.contains(probe), actual.contains(probe));
        assertEquals(oracle.indexOf(probe), actual.indexOf(probe));
        assertEquals(oracle.lastIndexOf(probe), actual.lastIndexOf(probe));
      }
    }
  }

  @Test
  public void searchesOnEmptyAndTailOnlyVectorsMatchList() {
    for (List<Integer> oracle :
        Arrays.asList(Collections.<Integer>emptyList(), Arrays.asList(1, null, 1))) {
      Vector.Immutable<Integer> vector = Vector.Immutable.of();
      Vector.Transient<Integer> builder = Vector.Transient.of();
      for (Integer value : oracle) {
        vector = vector.pushBack(value);
        builder.pushBack(value);
      }
      for (Vector<Integer> actual : Arrays.asList(vector, vector.asTransient(), builder)) {
        assertEquals(oracle.isEmpty(), actual.isEmpty());
        for (Integer probe : Arrays.asList(1, null, 2)) {
          assertEquals(oracle.contains(probe), actual.contains(probe));
          assertEquals(oracle.indexOf(probe), actual.indexOf(probe));
          assertEquals(oracle.lastIndexOf(probe), actual.lastIndexOf(probe));
        }
      }
    }
  }

  @Test
  public void listMutatorsThrowEvenWhenTheyWouldChangeNothing() {
    final List<Supplier<List<Integer>>> sources =
        Arrays.asList(
            () -> Vector.Immutable.of(1, 2, 3),
            Vector.Immutable::of,
            () -> Vector.Transient.of(1, 2, 3),
            Vector.Transient::of,
            () -> Vector.Immutable.of(0, 1, 2, 3).subList(1, 4),
            () -> Vector.Immutable.of(1, 2, 3).subList(1, 1),
            () -> Vector.Transient.of(0, 1, 2, 3).subList(1, 4),
            () -> Vector.Transient.of(1, 2, 3).subList(1, 1));
    for (Supplier<List<Integer>> source : sources) {
      final List<Consumer<List<Integer>>> mutators =
          Arrays.asList(
              list -> list.add(4),
              list -> list.add(0, 4),
              list -> list.set(0, 4),
              list -> list.remove(0),
              list -> list.remove((Object) 1),
              list -> list.remove((Object) 9),
              list -> list.addAll(Collections.emptyList()),
              list -> list.addAll(Arrays.asList(4)),
              list -> list.addAll(0, Collections.emptyList()),
              list -> list.removeAll(Collections.singletonList(9)),
              list -> list.retainAll(Arrays.asList(1, 2, 3)),
              List::clear,
              list -> list.sort(null),
              list -> list.replaceAll(x -> x),
              list -> list.removeIf(x -> false));
      for (int i = 0; i < mutators.size(); i++) {
        final List<Integer> list = source.get();
        final List<Integer> before = new ArrayList<>(list);
        final Consumer<List<Integer>> mutator = mutators.get(i);
        assertThrows(
            "mutator " + i + " on " + list.getClass().getSimpleName() + " " + before,
            UnsupportedOperationException.class,
            () -> mutator.accept(list));
        assertEquals(before, list);
      }
    }
  }

  @Test
  public void concatenateAcceptsForeignImmutableOperand() {
    Vector.Immutable<Integer> right = foreignView(Vector.Immutable.of(7, null, 2, 7));
    Vector.Immutable<Integer> empty = Vector.Immutable.of();
    Vector.Immutable<Integer> left = Vector.Immutable.of(3, null);

    Vector.Immutable<Integer> rebuilt = empty.concatenate(right);
    assertEquals(Arrays.asList(7, null, 2, 7), rebuilt);
    assertEquals(Arrays.asList(3, null, 7, null, 2, 7), left.concatenate(right));
    assertEquals(Collections.emptyList(), empty);
    assertEquals(Arrays.asList(3, null), left);
    assertEquals(Arrays.asList(7, null, 2, 7), right);
  }

  @Test
  public void concatenateAcceptsLongForeignImmutableOperand() {
    final List<Integer> elements = new ArrayList<>();
    Vector.Immutable<Integer> source = Vector.Immutable.of();
    for (int i = 0; i < 2000; i++) {
      elements.add(i % 5 == 1 ? null : i);
      source = source.pushBack(elements.get(i));
    }
    final Vector.Immutable<Integer> right = foreignView(source);
    // The left operand is empty, has no tree, or has a tree.
    for (int leftSize : new int[] {0, 2, 100}) {
      final List<Integer> expected = new ArrayList<>();
      Vector.Immutable<Integer> left = Vector.Immutable.of();
      for (int i = 0; i < leftSize; i++) {
        expected.add(-1 - i);
        left = left.pushBack(-1 - i);
      }
      expected.addAll(elements);
      assertEquals("left size " + leftSize, expected, left.concatenate(right));
    }
    assertEquals(elements, right);
  }

  @Test
  public void concatenateRejectsInconsistentForeignSizes() {
    for (Vector.Immutable<Integer> left :
        Arrays.asList(Vector.Immutable.<Integer>of(), Vector.Immutable.of(1))) {
      for (Vector.Immutable<Integer> right :
          Arrays.asList(
              foreignView(Vector.Immutable.<Integer>of(), -1),
              foreignView(Vector.Immutable.<Integer>of(), 1),
              foreignView(Vector.Immutable.of(2), 0),
              foreignView(Vector.Immutable.of(2, 3), 1))) {
        assertThrows(IllegalArgumentException.class, () -> left.concatenate(right));
      }
    }
    Vector.Immutable<Integer> full = foreignView(Vector.Immutable.of(2), Integer.MAX_VALUE);
    assertThrows(ArithmeticException.class, () -> Vector.Immutable.of(1).concatenate(full));
  }

  private static <T> Vector.Immutable<T> foreignView(Vector.Immutable<T> delegate) {
    return foreignView(delegate, delegate.size());
  }

  @SuppressWarnings("unchecked")
  private static <T> Vector.Immutable<T> foreignView(Vector.Immutable<T> delegate, int size) {
    Class<?> api = Vector.Immutable.class;
    return (Vector.Immutable<T>)
        Proxy.newProxyInstance(
            api.getClassLoader(),
            new Class<?>[] {api},
            (proxy, method, args) -> {
              if (method.getName().equals("size")) {
                return size;
              }
              try {
                return method.invoke(delegate, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
  }

  @Test
  public void emptyIndexBoundsAndInsertionAtZero() {
    checkIndexContracts(Vector.Immutable.of(), Collections.emptyList());
  }

  @Test
  public void nonemptyIndexBoundsAndInsertionAtEnd() {
    checkIndexContracts(Vector.Immutable.of(3, null, 7), Arrays.asList(3, null, 7));
  }

  private static void checkIndexContracts(
      Vector.Immutable<Integer> source, List<Integer> expected) {
    Vector.Transient<Integer> builder = source.asTransient();
    int size = expected.size();
    for (int i : new int[] {-1, size, size + 1}) {
      assertRejected(expected, source, () -> source.get(i));
      assertRejected(expected, source, () -> source.update(i, 99));
      assertRejected(expected, source, () -> source.delete(i));
      assertRejected(expected, builder, () -> builder.get(i));
      assertRejected(expected, builder, () -> builder.update(i, 99));
      assertRejected(expected, builder, () -> builder.delete(i));
      if (i != size) {
        assertRejected(expected, source, () -> source.insertAt(i, 99));
        assertRejected(expected, builder, () -> builder.insertAt(i, 99));
      }
    }

    List<Integer> appended = new ArrayList<>(expected);
    appended.add(99);
    assertEquals(appended, source.insertAt(size, 99));
    assertTrue(builder.insertAt(size, 99));
    assertEquals(appended, builder.freeze());
    assertEquals(expected, source);
  }

  private static void assertRejected(List<?> expected, Vector<?> receiver, Runnable operation) {
    assertThrows(IndexOutOfBoundsException.class, operation::run);
    assertEquals(expected, receiver);
  }
}
