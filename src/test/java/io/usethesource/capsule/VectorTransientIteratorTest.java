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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Random;
import java.util.Spliterator;
import java.util.function.Consumer;
import org.junit.Test;

public class VectorTransientIteratorTest {

  private static final int SIZE = 100;

  private static Vector.Immutable<Integer> immutable() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < SIZE; i++) {
      vector = vector.pushBack(i);
    }
    return vector;
  }

  private static Vector.Transient<Integer> fromImmutable() {
    return immutable().asTransient();
  }

  private static Vector.Transient<Integer> builtInPlace() {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < SIZE; i++) {
      builder.pushBack(i);
    }
    return builder;
  }

  private static void assertUpdateAheadIsVisible(
      Vector.Transient<Integer> builder, int position, boolean listIterator) {
    final Iterator<Integer> iterator = listIterator ? builder.listIterator() : builder.iterator();
    for (int i = 0; i < 10; i++) {
      assertEquals(Integer.valueOf(i), iterator.next());
    }
    builder.update(position, -position);
    for (int i = 10; i < SIZE; i++) {
      assertEquals(
          "position " + position + ", element " + i,
          Integer.valueOf(i == position ? -position : i),
          iterator.next());
    }
    assertFalse(iterator.hasNext());
  }

  @Test
  public void iteratorsSeeUpdatesAheadOfTheCursor() {
    for (boolean listIterator : new boolean[] {false, true}) {
      for (int position : new int[] {11, 40, 95, 99}) {
        assertUpdateAheadIsVisible(fromImmutable(), position, listIterator);
        assertUpdateAheadIsVisible(builtInPlace(), position, listIterator);
      }
    }
  }

  private static void assertFailsFast(
      String operation, Consumer<Vector.Transient<Integer>> mutation) {
    for (boolean listIterator : new boolean[] {false, true}) {
      final Vector.Transient<Integer> builder = builtInPlace();
      final Iterator<Integer> iterator =
          listIterator ? builder.listIterator(5) : builder.iterator();
      iterator.next();
      mutation.accept(builder);
      assertThrows(operation, ConcurrentModificationException.class, iterator::next);
    }
  }

  @Test
  public void structuralChangesDuringIterationFailFast() {
    assertFailsFast("pushBack", builder -> builder.pushBack(-1));
    assertFailsFast("pushFront", builder -> builder.pushFront(-1));
    assertFailsFast("insertAt", builder -> builder.insertAt(50, -1));
    assertFailsFast("delete", builder -> builder.delete(50));
  }

  @Test
  public void deletionThatMovesEndToCursorCannotSilentlyEndTraversal() {
    Vector.Transient<Integer> builder = Vector.Transient.of(1, 2);
    assertThrows(
        ConcurrentModificationException.class, () -> builder.forEach(x -> builder.delete(0)));
    Vector.Transient<Integer> remaining = Vector.Transient.of(1, 2);
    assertThrows(
        ConcurrentModificationException.class,
        () -> remaining.iterator().forEachRemaining(x -> remaining.delete(0)));
  }

  @Test
  public void shrinkingDuringForEachFailsFast() {
    final Vector.Transient<Integer> builder = Vector.Transient.of(0, 1, 2);
    assertThrows(
        ConcurrentModificationException.class,
        () -> {
          for (Integer item : builder) {
            if (item == 2) {
              builder.delete(0);
            }
          }
        });
  }

  @Test
  public void bidirectionalWalksAgreeWithGet() {
    final Vector.Transient<Integer> builder = fromImmutable();
    builder.pushFront(-1);
    for (int i = 0; i < 70; i++) {
      builder.pushBack(1000 + i);
    }
    final Random random = new Random(7);
    for (int start : new int[] {0, 1, 31, 32, 33, builder.size() - 1, builder.size()}) {
      final ListIterator<Integer> iterator = builder.listIterator(start);
      int cursor = start;
      for (int step = 0; step < 2000; step++) {
        if (random.nextBoolean() && iterator.hasNext()) {
          assertEquals(cursor, iterator.nextIndex());
          assertEquals(builder.get(cursor), iterator.next());
          cursor++;
        } else if (iterator.hasPrevious()) {
          assertEquals(cursor - 1, iterator.previousIndex());
          assertEquals(builder.get(cursor - 1), iterator.previous());
          cursor--;
        }
      }
    }
  }

  @Test
  public void listIteratorRejectsOutOfRangeStart() {
    final Vector.Transient<Integer> builder = builtInPlace();
    for (int start : new int[] {-1, SIZE + 1}) {
      assertThrows(
          "listIterator(" + start + ")",
          IndexOutOfBoundsException.class,
          () -> builder.listIterator(start));
    }
  }

  @Test
  public void searchesFindElementsInTreeAndTail() {
    final Vector.Transient<Integer> builder = builtInPlace();
    builder.update(3, null);
    builder.update(97, null);
    builder.update(50, 7);
    builder.update(98, 7);
    assertEquals(3, builder.indexOf(null));
    assertEquals(97, builder.lastIndexOf(null));
    assertEquals(7, builder.indexOf(7));
    assertEquals(98, builder.lastIndexOf(7));
    assertEquals(99, builder.indexOf(99));
    assertEquals(-1, builder.indexOf(SIZE));
    assertTrue(builder.contains(99));
    assertTrue(builder.contains(null));
    assertFalse(builder.contains(SIZE));
  }

  private static Vector.Transient<Integer> relaxedBuilder() {
    final Vector.Transient<Integer> builder = fromImmutable();
    builder.pushFront(-1);
    builder.insertAt(40, -2);
    for (int i = 0; i < 70; i++) {
      builder.pushBack(1000 + i);
    }
    return builder;
  }

  private static List<Integer> byIndex(Vector.Transient<Integer> builder) {
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < builder.size(); i++) {
      expected.add(builder.get(i));
    }
    return expected;
  }

  private static void drain(Spliterator<Integer> spliterator, List<Integer> sink) {
    final long size = spliterator.estimateSize();
    final Spliterator<Integer> prefix = spliterator.trySplit();
    if (size >= 2) {
      assertNotNull("no split of " + size + " elements", prefix);
    }
    if (prefix == null) {
      spliterator.forEachRemaining(sink::add);
      return;
    }
    assertEquals(size, prefix.estimateSize() + spliterator.estimateSize());
    assertTrue(prefix.estimateSize() < size && spliterator.estimateSize() < size);
    drain(prefix, sink);
    drain(spliterator, sink);
  }

  @Test
  public void spliteratorSplitsAndVisitsElementsInOrder() {
    for (Vector.Transient<Integer> builder : Arrays.asList(relaxedBuilder(), builtInPlace())) {
      final Spliterator<Integer> spliterator = builder.spliterator();
      assertTrue(
          spliterator.hasCharacteristics(
              Spliterator.ORDERED | Spliterator.SIZED | Spliterator.SUBSIZED));
      assertFalse(spliterator.hasCharacteristics(Spliterator.IMMUTABLE));
      final List<Integer> sink = new ArrayList<>();
      drain(spliterator, sink);
      assertEquals(byIndex(builder), sink);
      assertEquals(
          builder.stream().mapToLong(Integer::longValue).sum(),
          builder.parallelStream().mapToLong(Integer::longValue).sum());
    }
  }

  @Test
  public void spliteratorStopsAtAStructuralChangeInTheTail() {
    final Vector.Transient<Integer> builder = builtInPlace();
    final List<Integer> delivered = new ArrayList<>();
    assertThrows(
        ConcurrentModificationException.class,
        () ->
            builder
                .spliterator()
                .forEachRemaining(item -> {
                  delivered.add(item);
                  if (item == SIZE - 3) {
                    builder.delete(0);
                  }
                }));
    assertEquals(SIZE - 2, delivered.size());
  }

  @Test
  public void spliteratorStopsAtAStructuralChangeInTheHead() {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 9; i >= 0; i--) {
      builder.pushFront(i);
    }
    for (int i = 10; i < SIZE; i++) {
      builder.pushBack(i);
    }
    final List<Integer> delivered = new ArrayList<>();
    assertThrows(
        ConcurrentModificationException.class,
        () ->
            builder
                .spliterator()
                .forEachRemaining(item -> {
                  delivered.add(item);
                  if (item == 3) {
                    builder.pushBack(-1);
                  }
                }));
    assertEquals(Arrays.asList(0, 1, 2, 3), delivered);
  }

  @Test
  public void spliteratorBindsAtFirstTraversal() {
    final Vector.Transient<Integer> builder = builtInPlace();
    final Spliterator<Integer> spliterator = builder.spliterator();
    builder.pushBack(-1);
    final List<Integer> sink = new ArrayList<>();
    try {
      spliterator.forEachRemaining(sink::add);
    } catch (ConcurrentModificationException e) {
      throw new AssertionError("spliterator was bound before its first traversal", e);
    }
    assertEquals(byIndex(builder), sink);
  }

  @Test
  public void spliteratorStopsAtAStructuralChange() {
    final Vector.Transient<Integer> builder = builtInPlace();
    final List<Integer> delivered = new ArrayList<>();
    assertThrows(
        ConcurrentModificationException.class,
        () ->
            builder
                .spliterator()
                .forEachRemaining(item -> {
                  delivered.add(item);
                  if (item == 10) {
                    builder.pushBack(-1);
                  }
                }));
    assertEquals(11, delivered.size());
  }

  @Test
  public void spliteratorSeesUpdatesAheadOfTheCursor() {
    for (Vector.Transient<Integer> builder : Arrays.asList(fromImmutable(), builtInPlace())) {
      final List<Integer> delivered = new ArrayList<>();
      builder
          .spliterator()
          .forEachRemaining(item -> {
            delivered.add(item);
            if (item == 5) {
              builder.update(20, -20);
              builder.update(50, -50);
              builder.update(98, -98);
            }
          });
      assertEquals(Integer.valueOf(-20), delivered.get(20));
      assertEquals(Integer.valueOf(-50), delivered.get(50));
      assertEquals(Integer.valueOf(-98), delivered.get(98));
    }
  }

  @Test
  public void spliteratorReportsAChangeDuringTheLastElement() {
    final Vector.Transient<Integer> forEach = builtInPlace();
    assertThrows(
        ConcurrentModificationException.class,
        () ->
            forEach
                .spliterator()
                .forEachRemaining(item -> {
                  if (item == SIZE - 1) {
                    forEach.pushBack(-1);
                  }
                }));
    final Vector.Transient<Integer> advance = builtInPlace();
    final Spliterator<Integer> spliterator = advance.spliterator();
    assertThrows(
        ConcurrentModificationException.class,
        () -> {
          while (spliterator.tryAdvance(
              item -> {
                if (item == SIZE - 1) {
                  advance.delete(0);
                }
              })) {}
        });
  }

  @Test
  public void spliteratorSplitAfterPartialTraversalCoversTheRest() {
    final Vector.Transient<Integer> builder = relaxedBuilder();
    final Spliterator<Integer> spliterator = builder.spliterator();
    final List<Integer> sink = new ArrayList<>();
    for (int i = 0; i < 40; i++) {
      assertTrue(spliterator.tryAdvance(sink::add));
    }
    final Spliterator<Integer> prefix = spliterator.trySplit();
    assertNotNull(prefix);
    prefix.forEachRemaining(sink::add);
    spliterator.forEachRemaining(sink::add);
    assertEquals(byIndex(builder), sink);
  }

  @Test
  public void spliteratorReportsStructuralChangesAfterBinding() {
    final Vector.Transient<Integer> sized = builtInPlace();
    final Spliterator<Integer> boundBySize = sized.spliterator();
    assertEquals(SIZE, boundBySize.estimateSize());
    sized.pushBack(-1);
    final List<Integer> delivered = new ArrayList<>();
    assertThrows(
        ConcurrentModificationException.class, () -> boundBySize.forEachRemaining(delivered::add));
    assertEquals(0, delivered.size());
    final Vector.Transient<Integer> split = builtInPlace();
    final Spliterator<Integer> suffix = split.spliterator();
    final Spliterator<Integer> prefix = suffix.trySplit();
    split.pushBack(-1);
    assertThrows(
        ConcurrentModificationException.class, () -> prefix.forEachRemaining(delivered::add));
    assertThrows(ConcurrentModificationException.class, () -> suffix.tryAdvance(delivered::add));
    assertEquals(0, delivered.size());
  }
}
