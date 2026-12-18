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
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Random;
import java.util.Spliterator;
import java.util.function.Supplier;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

public class PersistentRelaxedVectorDifferentialTest {

  private static final int[] BOUNDARIES = {
    0, 1, 2, 31, 32, 33, 63, 64, 65, 1023, 1024, 1025, 32767, 32768, 32769
  };

  @Rule public final Timeout timeout = Timeout.seconds(120);

  @Test
  public void retainedVectorsMatchArrayListUnderRandomOperations() {
    new RetainedPoolTrace(1, 50_000).run(3_000);
  }

  @Test
  public void shortTracesMatchArrayList() {
    for (long seed = 1; seed <= 100; seed++) {
      shortTrace(seed, 400);
    }
  }

  @Test
  public void transientIteratorsMatchArrayListUnderInterference() {
    final Random random = new Random(7);
    final List<Vector.Immutable<Integer>> sources = sourceShapes(random);
    for (int round = 0; round < 400; round++) {
      final Vector.Immutable<Integer> source = sources.get(random.nextInt(sources.size()));
      try {
        iteratorRound(random, source);
      } catch (RuntimeException | AssertionError e) {
        throw new AssertionError("round " + round + ", source size " + source.size(), e);
      }
    }
  }

  @Test
  public void transientSpliteratorsSeeUpdatesAndFailOnStructuralChanges() {
    final Random random = new Random(11);
    final List<Vector.Immutable<Integer>> sources = sourceShapes(random);
    for (int round = 0; round < 400; round++) {
      final Vector.Immutable<Integer> source = sources.get(random.nextInt(sources.size()));
      try {
        spliteratorRound(random, source, random.nextInt(3) == 0);
      } catch (RuntimeException | AssertionError e) {
        throw new AssertionError("round " + round + ", source size " + source.size(), e);
      }
    }
  }

  private static final class RetainedPoolTrace {

    private final long seed;
    private final int maxSize;
    private final Random random;
    private final List<Vector.Immutable<Integer>> vectors = new ArrayList<>();
    private final List<List<Integer>> oracles = new ArrayList<>();
    private int counter = 0;

    RetainedPoolTrace(long seed, int maxSize) {
      this.seed = seed;
      this.maxSize = maxSize;
      this.random = new Random(seed);
    }

    void run(int steps) {
      retain(Vector.Immutable.of(), new ArrayList<>());
      for (int kind = 0; kind < 3; kind++) {
        final List<Integer> oracle = new ArrayList<>();
        retain(build(kind, random.nextInt(3000), oracle), oracle);
      }
      String operation = "setup";
      for (int step = 0; step < steps; step++) {
        final int slot = random.nextInt(vectors.size());
        final Vector.Immutable<Integer> source = vectors.get(slot);
        final List<Integer> expectedSource = oracles.get(slot);
        final int sourceSize = expectedSource.size();
        final List<Integer> expectedResult = new ArrayList<>(expectedSource);
        int choice = random.nextInt(14);
        if (sourceSize > maxSize && choice < 9) {
          choice = 4 + random.nextInt(2);
        }
        try {
          final Vector.Immutable<Integer> result;
          switch (choice) {
            case 0:
              {
                final int count = 1 + random.nextInt(random.nextBoolean() ? 40 : 1500);
                operation = "pushBack x" + count + " on " + sourceSize;
                Vector.Immutable<Integer> updated = source;
                for (int i = 0; i < count; i++) {
                  final int value = counter++;
                  updated = updated.pushBack(value);
                  expectedResult.add(value);
                }
                result = updated;
                break;
              }
            case 1:
              {
                final int count = 1 + random.nextInt(random.nextBoolean() ? 40 : 1500);
                operation = "pushFront x" + count + " on " + sourceSize;
                Vector.Immutable<Integer> updated = source;
                for (int i = 0; i < count; i++) {
                  final int value = counter++;
                  updated = updated.pushFront(value);
                  expectedResult.add(0, value);
                }
                result = updated;
                break;
              }
            case 2:
            case 3:
              {
                final int otherSlot =
                    random.nextInt(4) == 0 ? slot : random.nextInt(vectors.size());
                operation = "concatenate " + sourceSize + " + " + oracles.get(otherSlot).size();
                if ((long) sourceSize + oracles.get(otherSlot).size() > 3_000_000) {
                  continue;
                }
                result = source.concatenate(vectors.get(otherSlot));
                expectedResult.addAll(oracles.get(otherSlot));
                break;
              }
            case 4:
              {
                final int count = pickCount(sourceSize);
                operation = "take " + count + " of " + sourceSize;
                result = source.take(count);
                expectedResult.subList(count, sourceSize).clear();
                break;
              }
            case 5:
              {
                final int count = pickCount(sourceSize);
                operation = "drop " + count + " of " + sourceSize;
                result = source.drop(count);
                expectedResult.subList(0, count).clear();
                break;
              }
            case 6:
              {
                final int index = pickCount(sourceSize);
                final int value = counter++;
                operation = "insertAt " + index + " of " + sourceSize;
                result = source.insertAt(index, value);
                expectedResult.add(index, value);
                break;
              }
            case 7:
              {
                if (sourceSize == 0) {
                  continue;
                }
                final int index = Math.min(pickCount(sourceSize), sourceSize - 1);
                operation = "delete " + index + " of " + sourceSize;
                result = source.delete(index);
                expectedResult.remove(index);
                break;
              }
            case 8:
              {
                if (sourceSize == 0) {
                  continue;
                }
                final int index = Math.min(pickCount(sourceSize), sourceSize - 1);
                final int value = counter++;
                operation = "update " + index + " of " + sourceSize;
                result = source.update(index, value);
                expectedResult.set(index, value);
                break;
              }
            case 9:
              {
                final int from = pickCount(sourceSize);
                final int to = from + random.nextInt(sourceSize - from + 1);
                operation = "subList " + from + ", " + to + " of " + sourceSize;
                result = (Vector.Immutable<Integer>) source.subList(from, to);
                expectedResult.subList(to, sourceSize).clear();
                expectedResult.subList(0, from).clear();
                break;
              }
            case 10:
            case 11:
              {
                operation = "transient phase on " + sourceSize;
                result = transientPhase(source, expectedResult);
                break;
              }
            case 12:
              {
                final int count = 1 + random.nextInt(3000);
                operation = "fresh transient x" + count;
                expectedResult.clear();
                final Vector.Transient<Integer> builder = Vector.Transient.of();
                for (int i = 0; i < count; i++) {
                  final int value = counter++;
                  if (random.nextInt(10) == 0) {
                    builder.pushFront(value);
                    expectedResult.add(0, value);
                  } else {
                    builder.pushBack(value);
                    expectedResult.add(value);
                  }
                }
                result = builder.freeze();
                break;
              }
            default:
              {
                final int splitIndex = pickCount(sourceSize);
                operation = "split and rejoin at " + splitIndex + " of " + sourceSize;
                result = source.take(splitIndex).concatenate(source.drop(splitIndex));
                break;
              }
          }
          check(result, expectedResult, false);
          if (expectedResult.size() < 50_000) {
            assertTrue("equals", result.equals(expectedResult));
            assertEquals("hashCode", expectedResult.hashCode(), result.hashCode());
            checkEquality(result, expectedResult, source, expectedSource);
            final int cut = random.nextInt(expectedResult.size() + 1);
            checkEquality(
                result,
                expectedResult,
                result.take(cut).concatenate(result.drop(cut)),
                expectedResult);
            final int otherSlot = random.nextInt(vectors.size());
            checkEquality(result, expectedResult, vectors.get(otherSlot), oracles.get(otherSlot));
          }
          if (vectors.size() < 24) {
            retain(result, expectedResult);
          } else {
            final int victim = 1 + random.nextInt(vectors.size() - 1);
            vectors.set(victim, result);
            oracles.set(victim, expectedResult);
          }
          if (step % 500 == 0) {
            for (int i = 0; i < vectors.size(); i++) {
              check(vectors.get(i), oracles.get(i), oracles.get(i).size() < 400_000);
            }
          }
        } catch (RuntimeException | AssertionError e) {
          throw new AssertionError("seed " + seed + ", step " + step + ": " + operation, e);
        }
      }
      for (int i = 0; i < vectors.size(); i++) {
        check(vectors.get(i), oracles.get(i), true);
      }
    }

    private Vector.Immutable<Integer> transientPhase(
        Vector.Immutable<Integer> source, List<Integer> expectedResult) {
      final Vector.Transient<Integer> builder = source.asTransient();
      final List<Integer> before = new ArrayList<>(expectedResult);
      final int operations = 1 + random.nextInt(300);
      for (int step = 0; step < operations; step++) {
        final int size = expectedResult.size();
        final int choice = random.nextInt(7);
        if (choice <= 1) {
          final int value = counter++;
          builder.pushBack(value);
          expectedResult.add(value);
        } else if (choice == 2) {
          final int value = counter++;
          builder.pushFront(value);
          expectedResult.add(0, value);
        } else if (choice == 3) {
          final int index = pickCount(size);
          final int value = counter++;
          builder.insertAt(index, value);
          expectedResult.add(index, value);
        } else if (choice == 4 && size > 0) {
          final int index = Math.min(pickCount(size), size - 1);
          builder.delete(index);
          expectedResult.remove(index);
        } else if (choice == 5 && size > 0) {
          final int index = Math.min(pickCount(size), size - 1);
          final int value = counter++;
          builder.update(index, value);
          expectedResult.set(index, value);
        } else if (choice == 6 && size > 0) {
          final int index = random.nextInt(size);
          assertEquals("transient get " + index, expectedResult.get(index), builder.get(index));
        }
        assertEquals("transient size", expectedResult.size(), builder.size());
      }
      if (!expectedResult.isEmpty()) {
        final Integer probe = expectedResult.get(random.nextInt(expectedResult.size()));
        assertEquals("transient indexOf", expectedResult.indexOf(probe), builder.indexOf(probe));
        assertEquals(
            "transient lastIndexOf", expectedResult.lastIndexOf(probe), builder.lastIndexOf(probe));
      }
      if (expectedResult.size() < 5000) {
        assertTrue("transient equals", builder.equals(expectedResult));
        final boolean unchanged = expectedResult.equals(before);
        assertEquals("transient equals source", unchanged, builder.equals(source));
        assertEquals("source equals transient", unchanged, source.equals(builder));
        Vector.Immutable<Integer> rebuilt = Vector.Immutable.of();
        for (Integer value : expectedResult) {
          rebuilt = rebuilt.pushBack(value);
        }
        final Vector.Transient<Integer> otherBuilder = rebuilt.asTransient();
        assertTrue("transient equals rebuilt", builder.equals(rebuilt) && rebuilt.equals(builder));
        assertTrue(
            "transient equals transient",
            builder.equals(otherBuilder) && otherBuilder.equals(builder));
        if (!expectedResult.isEmpty()) {
          final int index = random.nextInt(expectedResult.size());
          otherBuilder.update(index, Objects.equals(expectedResult.get(index), -1) ? -2 : -1);
          assertFalse(
              "transient equals changed transient",
              builder.equals(otherBuilder) || otherBuilder.equals(builder));
        }
      }
      return builder.freeze();
    }

    private void checkEquality(
        Vector.Immutable<Integer> left,
        List<Integer> expectedLeft,
        Vector.Immutable<Integer> right,
        List<Integer> expectedRight) {
      final boolean equal = expectedLeft.equals(expectedRight);
      assertEquals("vector equals", equal, left.equals(right));
      assertEquals("vector equals, reversed", equal, right.equals(left));
      final Vector.Transient<Integer> builder = right.asTransient();
      assertEquals("equals transient", equal, left.equals(builder));
      assertEquals("transient equals", equal, builder.equals(left));
      if (equal && !expectedLeft.isEmpty()) {
        final int index = random.nextInt(expectedLeft.size());
        builder.update(index, Objects.equals(expectedLeft.get(index), -1) ? -2 : -1);
        assertFalse("equals after update at " + index, left.equals(builder));
        assertFalse("transient equals after update at " + index, builder.equals(left));
      }
    }

    private void check(Vector.Immutable<Integer> vector, List<Integer> oracle, boolean full) {
      PersistentRelaxedVectorOccupancy.check(vector);
      final int size = oracle.size();
      assertEquals("size", size, vector.size());
      if (full || size < 3000) {
        int visited = 0;
        for (Integer value : vector) {
          assertEquals("iterator at " + visited, oracle.get(visited), value);
          visited++;
        }
        assertEquals("iterator count", size, visited);
        for (int k = 0; k < size; k++) {
          assertEquals("get " + k, oracle.get(k), vector.get(k));
        }
      } else {
        for (int k = 0; k < 200; k++) {
          final int index = random.nextInt(size);
          assertEquals("get " + index, oracle.get(index), vector.get(index));
        }
        for (int boundary : BOUNDARIES) {
          for (int index : new int[] {boundary, size - 1 - boundary}) {
            if (index >= 0 && index < size) {
              assertEquals("get " + index, oracle.get(index), vector.get(index));
            }
          }
        }
      }
      if (size > 0) {
        final int start = random.nextInt(size + 1);
        final ListIterator<Integer> iterator = vector.listIterator(start);
        int cursor = start;
        for (int s = 0; s < 300; s++) {
          if (random.nextBoolean()) {
            if (cursor < size) {
              assertEquals("next at " + cursor, oracle.get(cursor), iterator.next());
              cursor++;
            }
          } else if (cursor > 0) {
            cursor--;
            assertEquals("previous at " + cursor, oracle.get(cursor), iterator.previous());
          }
          assertEquals("nextIndex", cursor, iterator.nextIndex());
        }
        final Integer probe = oracle.get(random.nextInt(size));
        assertEquals("indexOf " + probe, oracle.indexOf(probe), vector.indexOf(probe));
        assertEquals("lastIndexOf " + probe, oracle.lastIndexOf(probe), vector.lastIndexOf(probe));
        assertEquals("indexOf absent", -1, vector.indexOf(-5));
      }
      if (full || size < 3000 || random.nextInt(8) == 0) {
        assertSplitTraversal(random, vector, oracle);
      }
    }

    private int pickCount(int size) {
      switch (random.nextInt(4)) {
        case 0:
          return Math.min(BOUNDARIES[random.nextInt(BOUNDARIES.length)], size);
        case 1:
          return Math.max(0, size - BOUNDARIES[random.nextInt(BOUNDARIES.length)]);
        default:
          return random.nextInt(size + 1);
      }
    }

    private Vector.Immutable<Integer> build(int kind, int size, List<Integer> oracle) {
      Vector.Immutable<Integer> vector = Vector.Immutable.of();
      for (int i = 0; i < size; i++) {
        final int value = counter++;
        if (kind == 0 || (kind == 2 && random.nextBoolean())) {
          vector = vector.pushBack(value);
          oracle.add(value);
        } else {
          vector = vector.pushFront(value);
          oracle.add(0, value);
        }
      }
      return vector;
    }

    private void retain(Vector.Immutable<Integer> vector, List<Integer> oracle) {
      vectors.add(vector);
      oracles.add(oracle);
    }
  }

  private static void assertSplitTraversal(
      Random random, Vector.Immutable<Integer> vector, List<Integer> oracle) {
    final List<Integer> seen = new ArrayList<>();
    final Spliterator<Integer> spliterator = vector.spliterator();
    assertEquals(oracle.size(), spliterator.estimateSize());
    traverse(random, spliterator, seen, 4);
    assertEquals("split traversal", oracle, seen);
  }

  private static void traverse(
      Random random, Spliterator<Integer> spliterator, List<Integer> sink, int depth) {
    final long before = spliterator.estimateSize();
    final int advance = random.nextInt(3) == 0 ? random.nextInt(40) : 0;
    int advanced = 0;
    while (advanced < advance && spliterator.tryAdvance(sink::add)) {
      advanced++;
    }
    assertEquals("size after tryAdvance", before - advanced, spliterator.estimateSize());
    if (depth > 0 && random.nextBoolean()) {
      final Spliterator<Integer> prefix = spliterator.trySplit();
      if (prefix != null) {
        assertEquals(
            "sizes after trySplit",
            before - advanced,
            prefix.estimateSize() + spliterator.estimateSize());
        traverse(random, prefix, sink, depth - 1);
      }
      traverse(random, spliterator, sink, depth - 1);
      return;
    }
    spliterator.forEachRemaining(sink::add);
    assertEquals("size after forEachRemaining", 0, spliterator.estimateSize());
    assertFalse("tryAdvance after forEachRemaining", spliterator.tryAdvance(x -> sink.add(null)));
  }

  private static void shortTrace(long seed, int steps) {
    final Random random = new Random(seed);
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    List<Integer> oracle = new ArrayList<>();
    int step = 0;
    try {
      for (step = 0; step < steps; step++) {
        final int initialSize = oracle.size();
        switch (random.nextInt(12)) {
          case 0:
            {
              final int value = random.nextInt();
              vector = vector.pushBack(value);
              oracle.add(value);
              break;
            }
          case 1:
            {
              final int value = random.nextInt();
              vector = vector.pushFront(value);
              oracle.add(0, value);
              break;
            }
          case 2:
            {
              final int index = random.nextInt(initialSize + 1);
              final int value = random.nextInt();
              vector = vector.insertAt(index, value);
              oracle.add(index, value);
              break;
            }
          case 3:
            if (initialSize > 0) {
              final int index = random.nextInt(initialSize);
              vector = vector.delete(index);
              oracle.remove(index);
            }
            break;
          case 4:
            {
              final int count = random.nextInt(initialSize + 2) - 1;
              vector = vector.take(count);
              oracle =
                  new ArrayList<>(oracle.subList(0, Math.max(0, Math.min(count, initialSize))));
              break;
            }
          case 5:
            {
              final int count = random.nextInt(initialSize + 2) - 1;
              vector = vector.drop(count);
              oracle =
                  new ArrayList<>(
                      oracle.subList(Math.max(0, Math.min(count, initialSize)), initialSize));
              break;
            }
          case 6:
            if (initialSize < 50_000) {
              vector = vector.concatenate(vector);
              oracle.addAll(new ArrayList<>(oracle));
            }
            break;
          case 7:
            if (initialSize > 0) {
              final int index = random.nextInt(initialSize);
              final int value = random.nextInt();
              vector = vector.update(index, value);
              oracle.set(index, value);
            }
            break;
          case 8:
            {
              final int otherSize = random.nextInt(200);
              Vector.Immutable<Integer> otherVector = Vector.Immutable.of();
              final List<Integer> otherOracle = new ArrayList<>();
              for (int j = 0; j < otherSize; j++) {
                final int value = random.nextInt();
                if (random.nextBoolean()) {
                  otherVector = otherVector.pushBack(value);
                  otherOracle.add(value);
                } else {
                  otherVector = otherVector.pushFront(value);
                  otherOracle.add(0, value);
                }
              }
              if (random.nextBoolean()) {
                vector = vector.concatenate(otherVector);
                oracle.addAll(otherOracle);
              } else {
                vector = otherVector.concatenate(vector);
                otherOracle.addAll(oracle);
                oracle = otherOracle;
              }
              break;
            }
          case 9:
            {
              final Vector.Transient<Integer> builder = vector.asTransient();
              final int edits = random.nextInt(100);
              for (int j = 0; j < edits; j++) {
                final int currentSize = oracle.size();
                final int value = random.nextInt();
                switch (random.nextInt(5)) {
                  case 0:
                    builder.pushBack(value);
                    oracle.add(value);
                    break;
                  case 1:
                    builder.pushFront(value);
                    oracle.add(0, value);
                    break;
                  case 2:
                    if (currentSize > 0) {
                      final int index = random.nextInt(currentSize);
                      builder.update(index, value);
                      oracle.set(index, value);
                    }
                    break;
                  case 3:
                    {
                      final int index = random.nextInt(currentSize + 1);
                      builder.insertAt(index, value);
                      oracle.add(index, value);
                      break;
                    }
                  default:
                    if (currentSize > 0) {
                      final int index = random.nextInt(currentSize);
                      builder.delete(index);
                      oracle.remove(index);
                    }
                }
              }
              assertTrue("transient equals", builder.equals(oracle));
              vector = builder.freeze();
              break;
            }
          case 10:
            for (int k = 0; k < 40; k++) {
              final int value = random.nextInt();
              vector = vector.pushBack(value);
              oracle.add(value);
            }
            break;
          default:
            {
              final int count = random.nextInt(initialSize + 1);
              vector = vector.concatenate(vector.take(count));
              oracle.addAll(new ArrayList<>(oracle.subList(0, count)));
            }
        }
        PersistentRelaxedVectorOccupancy.check(vector);
        assertEquals("size", oracle.size(), vector.size());
        for (int q = 0; q < 20 && !oracle.isEmpty(); q++) {
          final int index = random.nextInt(oracle.size());
          assertEquals("get " + index, oracle.get(index), vector.get(index));
        }
        if (step % 10 == 0) {
          assertTrue("equals", vector.equals(oracle) && oracle.equals(vector));
          assertEquals("hashCode", oracle.hashCode(), vector.hashCode());
          final ListIterator<Integer> actual =
              vector.listIterator(random.nextInt(oracle.size() + 1));
          final ListIterator<Integer> expected = oracle.listIterator(actual.nextIndex());
          for (int q = 0; q < 200; q++) {
            if (random.nextBoolean()) {
              assertEquals("hasNext", expected.hasNext(), actual.hasNext());
              if (expected.hasNext()) {
                assertEquals("next", expected.next(), actual.next());
              }
            } else {
              assertEquals("hasPrevious", expected.hasPrevious(), actual.hasPrevious());
              if (expected.hasPrevious()) {
                assertEquals("previous", expected.previous(), actual.previous());
              }
            }
          }
          if (!oracle.isEmpty()) {
            final Integer probe = oracle.get(random.nextInt(oracle.size()));
            assertEquals("indexOf", oracle.indexOf(probe), vector.indexOf(probe));
            assertEquals("lastIndexOf", oracle.lastIndexOf(probe), vector.lastIndexOf(probe));
          }
        }
      }
    } catch (RuntimeException | AssertionError e) {
      throw new AssertionError("seed " + seed + ", step " + step + ", size " + oracle.size(), e);
    }
  }

  private static List<Vector.Immutable<Integer>> sourceShapes(Random random) {
    final List<Vector.Immutable<Integer>> shapes = new ArrayList<>();
    for (int size : new int[] {0, 7, 100, 2_000, 40_000}) {
      shapes.add(denseOf(0, size));
    }
    Vector.Immutable<Integer> prepended = Vector.Immutable.of();
    for (int i = 3_000; i > 0; i--) {
      prepended = prepended.pushFront(-i);
    }
    shapes.add(prepended);
    Vector.Immutable<Integer> chunks = Vector.Immutable.of();
    int next = 0;
    while (chunks.size() < 40_000) {
      final int length = 1 + random.nextInt(random.nextBoolean() ? 40 : 2_000);
      chunks = chunks.concatenate(denseOf(next, length));
      next += length;
    }
    shapes.add(chunks);
    shapes.add(chunks.drop(1_234).take(35_000));
    Vector.Immutable<Integer> inserted = denseOf(0, 5_000);
    for (int i = 0; i < 500; i++) {
      inserted = inserted.insertAt(random.nextInt(inserted.size() + 1), -1 - i);
    }
    shapes.add(inserted);
    return shapes;
  }

  private static Vector.Immutable<Integer> denseOf(int first, int length) {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int index = 0; index < length; index++) {
      builder.pushBack(first + index);
    }
    return builder.freeze();
  }

  private static void iteratorRound(Random random, Vector.Immutable<Integer> source) {
    final Vector.Transient<Integer> builder = source.asTransient();
    final List<Integer> oracle = new ArrayList<>(source);
    if (random.nextBoolean()) {
      for (int k = 0; k < 20 && !oracle.isEmpty(); k++) {
        final int index = random.nextInt(oracle.size());
        builder.update(index, -index);
        oracle.set(index, -index);
      }
    }
    int start = random.nextInt(oracle.size() + 1);
    ListIterator<Integer> actual = builder.listIterator(start);
    ListIterator<Integer> expected = oracle.listIterator(start);
    int counter = 1_000_000;
    for (int step = 0; step < 200; step++) {
      final int choice = random.nextInt(20);
      final String context = "step " + step + ", choice " + choice;
      if (choice < 7) {
        final ListIterator<Integer> expectedIterator = expected;
        final ListIterator<Integer> actualIterator = actual;
        assertEquals(context, outcome(expectedIterator::next), outcome(actualIterator::next));
      } else if (choice < 11) {
        final ListIterator<Integer> expectedIterator = expected;
        final ListIterator<Integer> actualIterator = actual;
        assertEquals(
            context, outcome(expectedIterator::previous), outcome(actualIterator::previous));
      } else if (choice < 17) {
        if (!oracle.isEmpty()) {
          final int index = nearCursor(random, expected.nextIndex(), oracle.size());
          final int value = counter++;
          builder.update(index, value);
          oracle.set(index, value);
        }
      } else if (choice < 19) {
        final int value = counter++;
        final int size = oracle.size();
        switch (random.nextInt(4)) {
          case 0:
            builder.pushBack(value);
            oracle.add(value);
            break;
          case 1:
            builder.pushFront(value);
            oracle.add(0, value);
            break;
          case 2:
            {
              final int index = random.nextInt(size + 1);
              builder.insertAt(index, value);
              oracle.add(index, value);
              break;
            }
          default:
            if (size > 0) {
              final int index = random.nextInt(size);
              builder.delete(index);
              oracle.remove(index);
            }
        }
      } else {
        start = random.nextInt(oracle.size() + 1);
        actual = builder.listIterator(start);
        expected = oracle.listIterator(start);
      }
      assertEquals(context + ", hasNext", expected.hasNext(), actual.hasNext());
      assertEquals(context + ", hasPrevious", expected.hasPrevious(), actual.hasPrevious());
      assertEquals(context + ", nextIndex", expected.nextIndex(), actual.nextIndex());
    }
    assertTrue("transient equals", builder.equals(oracle));
  }

  private static void spliteratorRound(
      Random random, Vector.Immutable<Integer> source, boolean structural) {
    final Vector.Transient<Integer> builder = source.asTransient();
    final List<Integer> oracle = new ArrayList<>(source);
    final int size = oracle.size();
    if (size == 0) {
      return;
    }
    if (random.nextBoolean()) {
      for (int k = 0; k < 20; k++) {
        final int index = random.nextInt(size);
        builder.update(index, -index);
        oracle.set(index, -index);
      }
    }
    final int[] changeAt = {-1};
    final int[] position = {0};
    final int[] counter = {2_000_000};
    final boolean[] changed = {false};
    final java.util.function.Consumer<Integer> action =
        element -> {
          if (!changed[0]) {
            assertEquals("element at " + position[0], oracle.get(position[0]), element);
          }
          if (position[0] == changeAt[0]) {
            if (structural) {
              builder.pushBack(counter[0]++);
              changed[0] = true;
            } else {
              for (int k = 0; k < 3; k++) {
                final int index = position[0] + random.nextInt(size - position[0]);
                final int value = counter[0]++;
                builder.update(index, value);
                oracle.set(index, value);
              }
            }
          } else if (!changed[0] && random.nextInt(64) == 0) {
            final int index = position[0] + random.nextInt(size - position[0]);
            final int value = counter[0]++;
            builder.update(index, value);
            oracle.set(index, value);
          }
          position[0]++;
        };
    final Spliterator<Integer> rest = builder.spliterator();
    try {
      final int advance = random.nextInt(3) == 0 ? random.nextInt(Math.min(size, 100)) : 0;
      for (int k = 0; k < advance; k++) {
        assertTrue(rest.tryAdvance(action));
      }
      final Spliterator<Integer> prefix = random.nextBoolean() ? rest.trySplit() : null;
      final int prefixEnd = prefix == null ? size : advance + (int) prefix.estimateSize();
      switch (random.nextInt(4)) {
        case 0:
          changeAt[0] = size - 1;
          break;
        case 1:
          changeAt[0] = Math.max(advance, prefixEnd - 1);
          break;
        default:
          changeAt[0] = advance + random.nextInt(size - advance);
      }
      if (prefix != null) {
        drain(random, prefix, action);
      }
      drain(random, rest, action);
      assertFalse("structural change went unnoticed", structural);
      assertEquals("elements traversed", size, position[0]);
    } catch (ConcurrentModificationException e) {
      assertTrue("unexpected " + e, structural && changed[0]);
      assertEquals("elements traversed before the failure", changeAt[0] + 1, position[0]);
    }
  }

  private static void drain(
      Random random,
      Spliterator<Integer> spliterator,
      java.util.function.Consumer<Integer> action) {
    if (random.nextBoolean()) {
      spliterator.forEachRemaining(action);
    } else {
      while (spliterator.tryAdvance(action)) {}
    }
  }

  private static int nearCursor(Random random, int cursor, int size) {
    switch (random.nextInt(3)) {
      case 0:
        return Math.min(size - 1, Math.max(0, cursor + random.nextInt(66) - 33));
      case 1:
        return Math.min(size - 1, cursor + random.nextInt(2_000));
      default:
        return random.nextInt(size);
    }
  }

  private static Object outcome(Supplier<Integer> step) {
    try {
      return Objects.requireNonNullElse(step.get(), "null");
    } catch (NoSuchElementException | ConcurrentModificationException e) {
      return e.getClass();
    }
  }
}
