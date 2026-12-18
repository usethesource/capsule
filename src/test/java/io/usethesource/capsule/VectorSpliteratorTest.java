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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Spliterator;
import java.util.stream.Collectors;
import org.junit.Test;

public class VectorSpliteratorTest {

  private static Vector.Immutable<Integer> appended(int from, int size) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(from + i);
    }
    return vector;
  }

  private static Vector.Immutable<Integer> prepended(int size) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = size - 1; i >= 0; i--) {
      vector = vector.pushFront(i);
    }
    return vector;
  }

  private static Vector.Immutable<Integer> concatenated(int size) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    int next = 0;
    int chunk = 1;
    while (next < size) {
      final int length = Math.min(chunk, size - next);
      vector = vector.concatenate(appended(next, length));
      next += length;
      chunk = chunk % 97 + 13;
    }
    return vector;
  }

  private static Map<String, Vector.Immutable<Integer>> shapes() {
    final Map<String, Vector.Immutable<Integer>> shapes = new LinkedHashMap<>();
    shapes.put("empty", Vector.Immutable.of());
    shapes.put("tail only", appended(0, 17));
    shapes.put("appended", appended(0, 5000));
    shapes.put("prepended", prepended(5000));
    shapes.put("concatenated", concatenated(5000));
    shapes.put("sliced", appended(0, 40_000).drop(1234).take(20_017));
    return shapes;
  }

  private static List<Integer> expected(Vector.Immutable<Integer> vector) {
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < vector.size(); i++) {
      expected.add(vector.get(i));
    }
    return expected;
  }

  private static void drainBySplitting(
      Spliterator<Integer> spliterator, List<Integer> sink, int depth) {
    final long before = spliterator.estimateSize();
    final Spliterator<Integer> prefix = depth < 12 ? spliterator.trySplit() : null;
    if (depth < 12 && before >= 2) {
      assertNotNull("no split of " + before + " elements at depth " + depth, prefix);
      assertTrue(prefix.estimateSize() > 0 && spliterator.estimateSize() > 0);
    }
    if (prefix == null) {
      if (depth % 2 == 0) {
        spliterator.forEachRemaining(sink::add);
      } else {
        while (spliterator.tryAdvance(sink::add)) {}
      }
      return;
    }
    assertEquals(before, prefix.estimateSize() + spliterator.estimateSize());
    drainBySplitting(prefix, sink, depth + 1);
    drainBySplitting(spliterator, sink, depth + 1);
  }

  @Test
  public void immutableAndTransientVectorsAreRandomAccess() {
    for (Map.Entry<String, Vector.Immutable<Integer>> entry : shapes().entrySet()) {
      assertTrue("immutable " + entry.getKey(), entry.getValue() instanceof RandomAccess);
      assertTrue(
          "transient " + entry.getKey(), entry.getValue().asTransient() instanceof RandomAccess);
    }
  }

  @Test
  public void spliteratorIsOrderedSizedSubsizedAndImmutable() {
    for (Map.Entry<String, Vector.Immutable<Integer>> entry : shapes().entrySet()) {
      final Spliterator<Integer> spliterator = entry.getValue().spliterator();
      final int required =
          Spliterator.ORDERED | Spliterator.SIZED | Spliterator.SUBSIZED | Spliterator.IMMUTABLE;
      assertTrue(entry.getKey(), spliterator.hasCharacteristics(required));
      assertEquals(entry.getKey(), entry.getValue().size(), spliterator.getExactSizeIfKnown());
    }
  }

  @Test
  public void recursiveSplitsVisitEveryElementOnceInOrder() {
    for (Map.Entry<String, Vector.Immutable<Integer>> entry : shapes().entrySet()) {
      final List<Integer> sink = new ArrayList<>();
      drainBySplitting(entry.getValue().spliterator(), sink, 0);
      assertEquals(entry.getKey(), expected(entry.getValue()), sink);
    }
  }

  @Test
  public void splitAfterPartialTraversalCoversTheRest() {
    for (Map.Entry<String, Vector.Immutable<Integer>> entry : shapes().entrySet()) {
      final Vector.Immutable<Integer> vector = entry.getValue();
      final Spliterator<Integer> spliterator = vector.spliterator();
      final List<Integer> sink = new ArrayList<>();
      for (int i = 0; i < 40 && spliterator.tryAdvance(sink::add); i++) {}
      final long remaining = spliterator.estimateSize();
      final Spliterator<Integer> prefix = spliterator.trySplit();
      if (remaining >= 2) {
        assertNotNull(
            entry.getKey() + ": no split of " + remaining + " remaining elements", prefix);
      }
      if (prefix != null) {
        prefix.forEachRemaining(sink::add);
      }
      spliterator.forEachRemaining(sink::add);
      assertEquals(entry.getKey(), expected(vector), sink);
      assertNull(entry.getKey(), spliterator.trySplit());
    }
  }

  private static Map<String, Vector.Immutable<Integer>> leafLoopShapes() {
    final Map<String, Vector.Immutable<Integer>> shapes = shapes();
    shapes.put("single leaf", appended(0, 33));
    shapes.put("three levels", appended(0, 40_000));
    shapes.put(
        "prepended and concatenated", prepended(700).concatenate(concatenated(900)).pushFront(-1));
    shapes.put("sliced relaxed", concatenated(9000).drop(517).take(7001));
    return shapes;
  }

  private static List<Integer> startPositions(int size) {
    final List<Integer> starts = new ArrayList<>();
    final int stride = size / 97 + 1;
    for (int start = 0; start <= size; start++) {
      if (start <= 200 || start >= size - 70 || start % stride == 0) {
        starts.add(start);
      }
    }
    return starts;
  }

  private static List<String> sources() {
    return Arrays.asList("immutable", "transient");
  }

  private static Spliterator<Integer> spliterator(Vector.Immutable<Integer> vector, String source) {
    return source.equals("immutable") ? vector.spliterator() : vector.asTransient().spliterator();
  }

  @Test
  public void forEachRemainingAfterTryAdvanceVisitsTheRest() {
    for (String source : sources()) {
      for (Map.Entry<String, Vector.Immutable<Integer>> entry : leafLoopShapes().entrySet()) {
        final Vector.Immutable<Integer> vector = entry.getValue();
        final List<Integer> expected = expected(vector);
        for (int start : startPositions(vector.size())) {
          final Spliterator<Integer> spliterator = spliterator(vector, source);
          final List<Integer> sink = new ArrayList<>();
          for (int i = 0; i < start; i++) {
            assertTrue(spliterator.tryAdvance(sink::add));
          }
          spliterator.forEachRemaining(sink::add);
          assertEquals(source + " " + entry.getKey() + " from " + start, expected, sink);
          assertEquals(0, spliterator.estimateSize());
          assertFalse(spliterator.tryAdvance(sink::add));
        }
      }
    }
  }

  @Test
  public void splitRangesVisitTheirElementsWithForEachRemaining() {
    for (String source : sources()) {
      for (Map.Entry<String, Vector.Immutable<Integer>> entry : leafLoopShapes().entrySet()) {
        final Vector.Immutable<Integer> vector = entry.getValue();
        final List<Integer> expected = expected(vector);
        for (int start : startPositions(vector.size())) {
          final Spliterator<Integer> suffix = spliterator(vector, source);
          final List<Integer> sink = new ArrayList<>();
          for (int i = 0; i < start; i++) {
            assertTrue(suffix.tryAdvance(sink::add));
          }
          final Spliterator<Integer> middle = suffix.trySplit();
          final Spliterator<Integer> prefix = middle == null ? null : middle.trySplit();
          for (Spliterator<Integer> range : Arrays.asList(prefix, middle, suffix)) {
            if (range != null) {
              final long size = range.estimateSize();
              final int before = sink.size();
              range.forEachRemaining(sink::add);
              assertEquals(
                  source + " " + entry.getKey() + " from " + start, size, sink.size() - before);
            }
          }
          assertEquals(source + " " + entry.getKey() + " from " + start, expected, sink);
        }
      }
    }
  }

  @Test
  public void transientForEachRemainingSeesUpdatesInLaterLeafGroups() {
    for (Map.Entry<String, Vector.Immutable<Integer>> entry : leafLoopShapes().entrySet()) {
      final Vector.Immutable<Integer> vector = entry.getValue();
      if (vector.size() < 2000) {
        continue;
      }
      final Vector.Transient<Integer> builder = vector.asTransient();
      final int last = vector.size() - 1;
      final List<Integer> updated = Arrays.asList(41, 1500, vector.size() / 2, last - 40, last);
      final List<Integer> delivered = new ArrayList<>();
      builder
          .spliterator()
          .forEachRemaining(item -> {
            delivered.add(item);
            if (delivered.size() == 41 || delivered.size() == 1600) {
              for (int position : updated) {
                if (position >= delivered.size()) {
                  builder.update(position, -position);
                }
              }
            }
          });
      final List<Integer> expected = expected(vector);
      for (int position : updated) {
        expected.set(position, -position);
      }
      assertEquals(entry.getKey(), expected, delivered);
    }
  }

  @Test
  public void parallelStreamsAgreeWithSequentialStreams() {
    final Vector.Immutable<Integer> vector = concatenated(100_000).pushFront(-1).drop(1);
    final List<Integer> sequential = vector.stream().collect(Collectors.toList());
    assertEquals(expected(vector), sequential);
    assertEquals(sequential, vector.parallelStream().collect(Collectors.toList()));
    assertEquals(
        vector.stream().mapToLong(Integer::longValue).sum(),
        vector.parallelStream().mapToLong(Integer::longValue).sum());
  }
}
