/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

public class PersistentRelaxedVectorBuilderInPlaceTest {

  private static final Field INNER_MUTATOR = field(InnerVectorNode.class, "mutator");
  private static final Field LEAF_MUTATOR = field(ContentVectorNode.class, "mutator");
  private static final Field TRANSIENT_MUTATOR = field(TransientRelaxedVector.class, "mutator");
  private static final Field HEAD_BUFFER = field(TransientRelaxedVector.class, "headBuffer");
  private static final Field HEAD_LENGTH = field(TransientRelaxedVector.class, "headLength");
  private static final Field TAIL_BUFFER = field(TransientRelaxedVector.class, "tailBuffer");
  private static final Field TAIL_LENGTH = field(TransientRelaxedVector.class, "tailLength");
  private static final Field SHIFT = field(TransientRelaxedVector.class, "shift");
  private static final Field PENDING = field(TransientRelaxedVector.class, "pending");
  private static final Field LENGTH = field(TransientRelaxedVector.class, "length");

  @Rule public final Timeout timeout = Timeout.seconds(300);

  @Test
  public void builderMatchesPersistentShapeAndArrayListOnSmallVectors() {
    for (long seed = 1; seed <= 40; seed++) {
      run(
          seed,
          Shape.values()[(int) (seed % Shape.values().length)],
          1 + (int) (seed * 37 % 300),
          1_500,
          50);
    }
  }

  @Test
  public void builderMatchesPersistentShapeAndArrayListOnMediumVectors() {
    for (long seed = 100; seed < 112; seed++) {
      run(
          seed,
          Shape.values()[(int) (seed % Shape.values().length)],
          5_000 + (int) (seed * 997 % 30_000),
          3_000,
          300);
    }
  }

  @Test
  public void builderMatchesPersistentShapeAndArrayListOnADepthFiveVector() {
    final int depthFourCapacity = 1 << 20;
    final int removalMargin = 1 << 14;
    final int size = depthFourCapacity + removalMargin;
    final int ops = 6_000;
    assertEquals(
        "steps on concatenated trees of depth five",
        ops,
        run(7, Shape.CONCATENATED, size, ops, 2_000)[5]);
    assertEquals(
        "steps on pushBack trees of depth five", ops, run(8, Shape.PUSH_BACK, size, ops, 2_000)[5]);
  }

  @Test
  public void fullBuffersMoveToOneLeafAcrossEndSwitches() {
    final int width = AbstractVectorNode.BIT_COUNT_OF_INDEX;
    final TransientRelaxedVector<Integer> builder =
        (TransientRelaxedVector<Integer>) Vector.Transient.<Integer>of();
    final List<Integer> expected = new ArrayList<>();
    for (int round = 0; round < 2 * width; round++) {
      boolean front = round % 2 == 0;
      Field length = front ? HEAD_LENGTH : TAIL_LENGTH;
      while ((int) read(length, builder) < width) {
        int value = expected.size();
        if (front) builder.pushFront(value);
        else builder.pushBack(value);
        expected.add(front ? 0 : expected.size(), value);
      }
      int index = front ? 0 : expected.size() - 1;
      builder.update(index, -round);
      expected.set(index, -round);
      Object full = read(front ? HEAD_BUFFER : TAIL_BUFFER, builder);
      if (front) builder.pushFront(null);
      else builder.pushBack(null);
      expected.add(front ? 0 : expected.size(), null);
      assertEquals("transferred buffer", Integer.valueOf(1), checkOwnership(builder).get(full));
    }
    Vector.Immutable<Integer> snapshot = builder.freeze();
    assertEquals(expected, snapshot);
    Vector.Transient<Integer> next = snapshot.asTransient();
    for (int i = 1; i < snapshot.size(); i += width) {
      next.update(i, Integer.MIN_VALUE);
    }
    assertEquals(expected, snapshot);
    assertEquals(Integer.valueOf(Integer.MIN_VALUE), next.freeze().get(1));
  }

  @Test
  public void buildersNeverWriteTheNodesOrSizeTablesOfAFrozenVector() {
    final Random random = new Random(42);
    for (Shape shape : Shape.values()) {
      final List<Integer> oracle = new ArrayList<>();
      final PersistentRelaxedVector<Integer> frozen = build(shape, 20_000, random, oracle);
      final Map<Object, Object> before = snapshotArrays(frozen.root);
      final int hash = frozen.hashCode();
      final TransientRelaxedVector<Integer> first =
          (TransientRelaxedVector<Integer>) frozen.asTransient();
      final TransientRelaxedVector<Integer> second =
          (TransientRelaxedVector<Integer>) frozen.asTransient();
      final List<Integer> firstOracle = new ArrayList<>(oracle);
      final List<Integer> secondOracle = new ArrayList<>(oracle);
      final int[] cluster = {0};
      for (int round = 0; round < 6; round++) {
        for (int k = 0; k < 400; k++) {
          edit(first, firstOracle, random, Pattern.values()[k % Pattern.values().length], cluster);
          edit(
              second,
              secondOracle,
              random,
              Pattern.values()[(k + 1) % Pattern.values().length],
              cluster);
        }
        assertFrozenUnchanged(shape, before, frozen, oracle);
        assertEquals(firstOracle, first);
        assertEquals(secondOracle, second);
      }
      assertEquals(oracle.hashCode(), hash);
      final PersistentRelaxedVector<Integer> firstFrozen =
          (PersistentRelaxedVector<Integer>) first.freeze();
      final PersistentRelaxedVector<Integer> secondFrozen =
          (PersistentRelaxedVector<Integer>) second.freeze();
      PersistentRelaxedVectorOccupancy.check(firstFrozen);
      PersistentRelaxedVectorOccupancy.check(secondFrozen);
      assertEquals(firstOracle, firstFrozen);
      assertEquals(secondOracle, secondFrozen);
      assertEquals(firstOracle.hashCode(), firstFrozen.hashCode());
    }
  }

  @Test
  public void frozenGenerationsSurviveInterleavedBuildersOnSharedStructure() {
    for (long seed = 1; seed <= 30; seed++) {
      final Shape shape = Shape.values()[(int) (seed % Shape.values().length)];
      final int size = seed % 6 == 0 ? 70_000 : (int) (seed * 1_237 % 9_000);
      runGenerations(seed, shape, size, seed % 6 == 0 ? 6_000 : 3_000);
    }
  }

  @Test
  public void builderMatchesPersistentShapeWhenAnEdgeDeleteEmptiesATreeOfOneElement() {
    Vector.Immutable<Integer> pushedFront = Vector.Immutable.of();
    Vector.Immutable<Integer> pushedBack = Vector.Immutable.of();
    for (int i = 0; i < 40; i++) {
      pushedFront = pushedFront.pushFront(i);
      pushedBack = pushedBack.pushBack(i);
    }
    deleteTheLastTreeElementFromAnEdge((PersistentRelaxedVector<Integer>) pushedFront, true);
    deleteTheLastTreeElementFromAnEdge((PersistentRelaxedVector<Integer>) pushedBack, false);
  }

  private static void deleteTheLastTreeElementFromAnEdge(
      PersistentRelaxedVector<Integer> source, boolean fromBack) {
    final List<Integer> oracle = new ArrayList<>(source);
    PersistentRelaxedVector<Integer> persistent = source;
    final TransientRelaxedVector<Integer> builder =
        (TransientRelaxedVector<Integer>) source.asTransient();
    while (treeLengthOf(builder) > 1) {
      final int index = (int) read(HEAD_LENGTH, builder) + (fromBack ? 0 : 1);
      builder.delete(index);
      persistent = (PersistentRelaxedVector<Integer>) persistent.delete(index);
      oracle.remove(index);
    }
    assertEquals("tree length before the edge delete", 1, treeLengthOf(builder));
    assertEquals(
        fromBack ? "tail length before the edge delete" : "head length before the edge delete",
        0,
        (int) read(fromBack ? TAIL_LENGTH : HEAD_LENGTH, builder));
    final int index = fromBack ? oracle.size() - 1 : 0;
    builder.delete(index);
    persistent = (PersistentRelaxedVector<Integer>) persistent.delete(index);
    oracle.remove(index);
    assertEquals("tree length after the edge delete", 0, treeLengthOf(builder));
    assertSameShape(persistent, viewOf(builder));
    checkBuilder(builder, persistent, oracle);
    final PersistentRelaxedVector<Integer> frozen =
        (PersistentRelaxedVector<Integer>) builder.freeze();
    assertSameShape(persistent, frozen);
    assertEquals(oracle, frozen);
  }

  @Test
  public void builderMatchesPersistentShapeWhenEdgeDeletesCollapseTheRoot() {
    Vector.Immutable<Integer> pushedFront = Vector.Immutable.of();
    Vector.Immutable<Integer> pushedBack = Vector.Immutable.of();
    for (int i = 0; i < 33 * 32 + 1; i++) {
      pushedFront = pushedFront.pushFront(i);
      pushedBack = pushedBack.pushBack(i);
    }
    for (Vector.Immutable<Integer> source : List.of(pushedFront, pushedBack)) {
      assertEquals("shift of the source", 10, ((PersistentRelaxedVector<Integer>) source).shift);
      drainFromAnEdge((PersistentRelaxedVector<Integer>) source, true);
      drainFromAnEdge((PersistentRelaxedVector<Integer>) source, false);
    }
  }

  private static void drainFromAnEdge(PersistentRelaxedVector<Integer> source, boolean fromBack) {
    final List<Integer> oracle = new ArrayList<>(source);
    PersistentRelaxedVector<Integer> persistent = source;
    final TransientRelaxedVector<Integer> builder =
        (TransientRelaxedVector<Integer>) source.asTransient();
    int collapsesAboveATree = 0;
    while (!oracle.isEmpty()) {
      final int index = fromBack ? oracle.size() - 1 : 0;
      final int shiftBefore = persistent.shift;
      builder.delete(index);
      persistent = (PersistentRelaxedVector<Integer>) persistent.delete(index);
      oracle.remove(index);
      if (persistent.shift < shiftBefore && persistent.root != PersistentRelaxedVector.EMPTY_NODE) {
        collapsesAboveATree++;
      }
      assertSameShape(persistent, viewOf(builder));
      if (oracle.size() % 100 == 0) {
        checkBuilder(builder, persistent, oracle);
      }
    }
    assertTrue(
        "root collapses above a non-empty tree " + collapsesAboveATree, collapsesAboveATree > 0);
    assertSameShape(persistent, (PersistentRelaxedVector<Integer>) builder.freeze());
  }

  static int treeLengthOf(TransientRelaxedVector<?> builder) {
    return (int) read(LENGTH, builder)
        - (int) read(HEAD_LENGTH, builder)
        - (int) read(TAIL_LENGTH, builder);
  }

  private static void assertFrozenUnchanged(
      Shape shape,
      Map<Object, Object> before,
      PersistentRelaxedVector<Integer> frozen,
      List<Integer> oracle) {
    assertEquals(
        shape + ": arrays of the frozen tree", before.size(), snapshotArrays(frozen.root).size());
    for (Map.Entry<Object, Object> entry : before.entrySet()) {
      if (entry.getKey() instanceof int[]) {
        assertArrayEquals(
            shape + ": size table of a frozen node",
            (int[]) entry.getValue(),
            (int[]) entry.getKey());
      } else {
        assertArrayEquals(
            shape + ": content of a frozen node",
            (Object[]) entry.getValue(),
            (Object[]) entry.getKey());
      }
    }
    assertEquals(shape + ": elements of the frozen vector", oracle, frozen);
  }

  private enum Shape {
    EMPTY,
    PUSH_BACK,
    PUSH_FRONT,
    CONCATENATED,
    INSERTED
  }

  private enum Pattern {
    RANDOM,
    CLUSTERED,
    FRONT,
    BACK,
    UPDATE,
    PUSH
  }

  private static PersistentRelaxedVector<Integer> build(
      Shape shape, int size, Random random, List<Integer> oracle) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    switch (shape) {
      case EMPTY:
        break;
      case PUSH_BACK:
        for (int i = 0; i < size; i++) {
          vector = vector.pushBack(i);
          oracle.add(i);
        }
        break;
      case PUSH_FRONT:
        for (int i = 0; i < size; i++) {
          vector = vector.pushFront(i);
          oracle.add(0, i);
        }
        break;
      case CONCATENATED:
        {
          int next = 0;
          while (oracle.size() < size) {
            final int chunk = Math.min(size - oracle.size(), 1 + random.nextInt(2_000));
            final Vector.Transient<Integer> part = Vector.Transient.of();
            for (int i = 0; i < chunk; i++) {
              part.pushBack(next);
              oracle.add(next++);
            }
            vector = vector.concatenate(part.freeze());
          }
          break;
        }
      case INSERTED:
        {
          final Vector.Transient<Integer> builder = Vector.Transient.of();
          for (int i = 0; i < size; i++) {
            final int index = random.nextInt(oracle.size() + 1);
            builder.insertAt(index, i);
            oracle.add(index, i);
          }
          vector = builder.freeze();
          break;
        }
      default:
        throw new AssertionError(shape);
    }
    return (PersistentRelaxedVector<Integer>) vector;
  }

  private static int position(Pattern pattern, Random random, int bound, int[] cluster) {
    switch (pattern) {
      case FRONT:
        return random.nextInt(Math.min(bound, 40));
      case BACK:
        return Math.max(0, bound - 1 - random.nextInt(40));
      case CLUSTERED:
        if (cluster[0] >= bound || random.nextInt(50) == 0) {
          cluster[0] = random.nextInt(bound);
        }
        return Math.min(bound - 1, Math.max(0, cluster[0] + random.nextInt(65) - 32));
      default:
        return random.nextInt(bound);
    }
  }

  private static void edit(
      Vector.Transient<Integer> builder,
      List<Integer> oracle,
      Random random,
      Pattern pattern,
      int[] cluster) {
    final int currentSize = oracle.size();
    final int value = random.nextInt();
    if (pattern == Pattern.UPDATE && currentSize > 0) {
      final int index = random.nextInt(currentSize);
      builder.update(index, value);
      oracle.set(index, value);
    } else if (pattern == Pattern.PUSH) {
      if (random.nextBoolean()) {
        builder.pushBack(value);
        oracle.add(value);
      } else {
        builder.pushFront(value);
        oracle.add(0, value);
      }
    } else if (currentSize > 0 && (random.nextInt(2) == 0 || currentSize > 60_000)) {
      final int index = position(pattern, random, currentSize, cluster);
      builder.delete(index);
      oracle.remove(index);
    } else {
      final int index = position(pattern, random, currentSize + 1, cluster);
      builder.insertAt(index, value);
      oracle.add(index, value);
    }
  }

  private static int[] run(long seed, Shape shape, int size, int ops, int checkInterval) {
    final Random random = new Random(seed);
    final List<Integer> oracle = new ArrayList<>();
    PersistentRelaxedVector<Integer> persistent = build(shape, size, random, oracle);
    TransientRelaxedVector<Integer> builder =
        (TransientRelaxedVector<Integer>) persistent.asTransient();
    final int[] cluster = {0};
    final int[] stepsByDepth = new int[8];
    int step = 0;
    try {
      for (step = 0; step < ops; step++) {
        final int currentSize = oracle.size();
        final int choice = random.nextInt(100);
        final Pattern pattern = Pattern.values()[random.nextInt(4)];
        final int value = random.nextInt();
        if (choice < 40 || currentSize == 0) {
          final int index = position(pattern, random, currentSize + 1, cluster);
          builder.insertAt(index, value);
          persistent = (PersistentRelaxedVector<Integer>) persistent.insertAt(index, value);
          oracle.add(index, value);
        } else if (choice < 80) {
          final int index = position(pattern, random, currentSize, cluster);
          builder.delete(index);
          persistent = (PersistentRelaxedVector<Integer>) persistent.delete(index);
          oracle.remove(index);
        } else if (choice < 88) {
          final int index = random.nextInt(currentSize);
          builder.update(index, value);
          persistent = (PersistentRelaxedVector<Integer>) persistent.update(index, value);
          oracle.set(index, value);
        } else if (choice < 93) {
          builder.pushBack(value);
          persistent = (PersistentRelaxedVector<Integer>) persistent.pushBack(value);
          oracle.add(value);
        } else if (choice < 98) {
          builder.pushFront(value);
          persistent = (PersistentRelaxedVector<Integer>) persistent.pushFront(value);
          oracle.add(0, value);
        } else if (choice < 99 && currentSize > 10) {
          final int burst = 1 + random.nextInt(Math.min(currentSize - 1, 200));
          for (int k = 0; k < burst; k++) {
            final int index = position(Pattern.values()[k % 4], random, oracle.size(), cluster);
            builder.delete(index);
            persistent = (PersistentRelaxedVector<Integer>) persistent.delete(index);
            oracle.remove(index);
          }
        } else {
          final PersistentRelaxedVector<Integer> frozen =
              (PersistentRelaxedVector<Integer>) builder.freeze();
          assertPublication(persistent, frozen, oracle);
          builder = (TransientRelaxedVector<Integer>) frozen.asTransient();
        }
        if (persistent.length > persistent.head.length + persistent.tail.length) {
          stepsByDepth[persistent.shift / PersistentRelaxedVector.BIT_PARTITION_SIZE + 1]++;
        }
        assertEquals(oracle.size(), builder.size());
        for (int k = 0; k < 4 && !oracle.isEmpty(); k++) {
          final int index = random.nextInt(oracle.size());
          assertEquals(oracle.get(index), builder.get(index));
        }
        if (step % checkInterval == 0) {
          checkBuilder(builder, persistent, oracle);
        }
      }
      checkBuilder(builder, persistent, oracle);
      final PersistentRelaxedVector<Integer> frozen =
          (PersistentRelaxedVector<Integer>) builder.freeze();
      assertPublication(persistent, frozen, oracle);
      assertEquals(oracle.hashCode(), frozen.hashCode());
    } catch (RuntimeException | AssertionError e) {
      throw new AssertionError(
          "seed " + seed + ", shape " + shape + ", size " + size + ", step " + step, e);
    }
    return stepsByDepth;
  }

  private static final class Generation {
    final PersistentRelaxedVector<Integer> vector;
    final List<Integer> expected;

    Generation(PersistentRelaxedVector<Integer> vector, List<Integer> expected) {
      this.vector = vector;
      this.expected = new ArrayList<>(expected);
      assertEquals(this.expected.hashCode(), vector.hashCode());
    }
  }

  private static final class LiveBuilder {
    TransientRelaxedVector<Integer> builder;
    final List<Integer> oracle;
    int hotspot;

    LiveBuilder(PersistentRelaxedVector<Integer> source, List<Integer> oracle, Random random) {
      this.builder = (TransientRelaxedVector<Integer>) source.asTransient();
      this.oracle = new ArrayList<>(oracle);
      this.hotspot = oracle.isEmpty() ? 0 : random.nextInt(oracle.size());
    }
  }

  private static void runGenerations(long seed, Shape shape, int size, int ops) {
    final Random random = new Random(seed);
    final List<Integer> oracle = new ArrayList<>();
    final PersistentRelaxedVector<Integer> source = build(shape, size, random, oracle);
    final List<Generation> history = new ArrayList<>();
    history.add(new Generation(source, oracle));
    final List<LiveBuilder> live = new ArrayList<>();
    live.add(new LiveBuilder(source, oracle, random));
    live.add(new LiveBuilder(source, oracle, random));
    int step = 0;
    try {
      for (step = 0; step < ops; step++) {
        final LiveBuilder selected = live.get(random.nextInt(live.size()));
        final int choice = random.nextInt(1_000);
        if (choice < 8) {
          final PersistentRelaxedVector<Integer> frozen =
              (PersistentRelaxedVector<Integer>) selected.builder.freeze();
          checkHistory(history);
          PersistentRelaxedVectorOccupancy.check(frozen);
          assertEquals(selected.oracle, frozen);
          history.add(new Generation(frozen, selected.oracle));
          selected.builder = (TransientRelaxedVector<Integer>) frozen.asTransient();
          if (live.size() < 5) {
            live.add(new LiveBuilder(frozen, selected.oracle, random));
          }
        } else if (choice < 12) {
          final Generation old = history.get(random.nextInt(history.size()));
          live.set(live.indexOf(selected), new LiveBuilder(old.vector, old.expected, random));
        } else {
          editAround(selected, random, choice);
        }
        if (step % 500 == 0) {
          checkHistory(history);
          for (LiveBuilder each : live) {
            checkLive(each);
          }
        }
      }
      checkHistory(history);
      for (LiveBuilder each : live) {
        checkLive(each);
        final PersistentRelaxedVector<Integer> frozen =
            (PersistentRelaxedVector<Integer>) each.builder.freeze();
        PersistentRelaxedVectorOccupancy.check(frozen);
        assertEquals(each.oracle, frozen);
        assertEquals(each.oracle.hashCode(), frozen.hashCode());
      }
      for (Generation generation : history) {
        PersistentRelaxedVectorOccupancy.check(generation.vector);
        assertEquals(generation.expected, generation.vector);
        assertEquals(generation.expected.hashCode(), new ArrayList<>(generation.vector).hashCode());
      }
    } catch (RuntimeException | AssertionError e) {
      throw new AssertionError(
          "seed " + seed + ", shape " + shape + ", size " + size + ", step " + step, e);
    }
  }

  private static void checkHistory(List<Generation> history) {
    for (int i = 0; i < history.size(); i++) {
      assertEquals(
          "elements of frozen generation " + i, history.get(i).expected, history.get(i).vector);
    }
  }

  private static void editAround(LiveBuilder state, Random random, int choice) {
    final List<Integer> oracle = state.oracle;
    final TransientRelaxedVector<Integer> builder = state.builder;
    final int size = oracle.size();
    final int value = random.nextInt();
    if (choice < 60 && size > 0) {
      final int index = random.nextInt(size);
      builder.update(index, value);
      oracle.set(index, value);
    } else if (choice < 80) {
      final int count = 1 + random.nextInt(300);
      for (int k = 0; k < count; k++) {
        final int index =
            Math.min(oracle.size(), Math.max(0, state.hotspot + random.nextInt(9) - 4));
        builder.insertAt(index, value + k);
        oracle.add(index, value + k);
      }
    } else if (choice < 100 && size > 0) {
      final int count = 1 + random.nextInt(Math.min(size, 1_500));
      for (int k = 0; k < count; k++) {
        final int index =
            Math.min(oracle.size() - 1, Math.max(0, state.hotspot + random.nextInt(65) - 32));
        builder.delete(index);
        oracle.remove(index);
      }
      if (!oracle.isEmpty()) {
        state.hotspot = random.nextInt(oracle.size());
      }
    } else if (choice < 103 && size > 0 && size < 20_000) {
      final boolean fromBack = random.nextBoolean();
      while (!oracle.isEmpty()) {
        final int index = fromBack ? oracle.size() - 1 : 0;
        builder.delete(index);
        oracle.remove(index);
        if (random.nextInt(97) == 0 && !oracle.isEmpty()) {
          builder.update(0, 0);
          oracle.set(0, 0);
        }
      }
    } else if (choice < 110) {
      if (random.nextBoolean()) {
        builder.pushBack(value);
        oracle.add(value);
      } else {
        builder.pushFront(value);
        oracle.add(0, value);
      }
    } else if (choice < 130 && size > 2) {
      final int index =
          random.nextBoolean()
              ? random.nextInt(Math.min(size, 40))
              : size - 1 - random.nextInt(Math.min(size, 40));
      if (random.nextBoolean()) {
        builder.delete(index);
        oracle.remove(index);
      } else {
        builder.insertAt(index, value);
        oracle.add(index, value);
      }
    } else if (choice < 560 || size == 0) {
      final int index = random.nextInt(size + 1);
      builder.insertAt(index, value);
      oracle.add(index, value);
    } else {
      final int index = random.nextInt(size);
      builder.delete(index);
      oracle.remove(index);
    }
  }

  private static void checkLive(LiveBuilder state) {
    final PersistentRelaxedVector<Integer> view = viewOf(state.builder);
    view.checkInvariants();
    PersistentRelaxedVectorOccupancy.check(state.builder);
    assertEquals(state.oracle, view);
    assertEquals(state.oracle, state.builder);
    assertEquals(state.oracle.hashCode(), state.builder.hashCode());
    checkOwnership(state.builder);
  }

  private static void checkBuilder(
      TransientRelaxedVector<Integer> builder,
      PersistentRelaxedVector<Integer> persistent,
      List<Integer> oracle) {
    final PersistentRelaxedVector<Integer> view = viewOf(builder);
    view.checkInvariants();
    assertEquals(oracle, view);
    assertEquals(oracle, builder);
    assertEquals(oracle, persistent);
    checkOwnership(builder);
    PersistentRelaxedVectorOccupancy.check(view.root, true, String.valueOf(read(PENDING, builder)));
    PersistentRelaxedVectorOccupancy.check(persistent.root, true, null);
  }

  // Deferred and eager repairs need not partition the same sequence alike.
  static void assertPublication(
      PersistentRelaxedVector<Integer> persistent,
      PersistentRelaxedVector<Integer> frozen,
      List<Integer> expected) {
    assertEquals(expected, persistent);
    assertEquals(expected, frozen);
    PersistentRelaxedVectorOccupancy.check(persistent);
    PersistentRelaxedVectorOccupancy.check(frozen);
  }

  private static Map<Object, Integer> checkOwnership(TransientRelaxedVector<Integer> builder) {
    final Object own = read(TRANSIENT_MUTATOR, builder);
    final IdentityHashMap<Object, Integer> arrays = new IdentityHashMap<>();
    final List<AbstractVectorNode<?>> owned = new ArrayList<>();
    walk(builder.peekRoot(), own, arrays, owned);
    for (AbstractVectorNode<?> node : owned) {
      if (node instanceof InnerVectorNode) {
        assertEquals(
            "owned children array shared",
            1,
            (int) arrays.get(((InnerVectorNode<?>) node).content));
      } else {
        assertEquals(
            "owned leaf array shared", 1, (int) arrays.get(((ContentVectorNode<?>) node).content));
      }
    }
    assertEquals("tail buffer in tree", null, arrays.get(read(TAIL_BUFFER, builder)));
    assertEquals("head buffer in tree", null, arrays.get(read(HEAD_BUFFER, builder)));
    return arrays;
  }

  private static void walk(
      AbstractVectorNode<?> node,
      Object own,
      IdentityHashMap<Object, Integer> arrays,
      List<AbstractVectorNode<?>> owned) {
    if (node instanceof InnerVectorNode) {
      final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
      if (read(INNER_MUTATOR, node) == own) {
        owned.add(node);
      }
      arrays.merge(inner.content, 1, Integer::sum);
      if (inner.cumulativeSizes.length != 0) {
        arrays.merge(inner.cumulativeSizes, 1, Integer::sum);
      }
      for (AbstractVectorNode<?> child : inner.content) {
        walk(child, own, arrays, owned);
      }
    } else {
      if (read(LEAF_MUTATOR, node) == own) {
        owned.add(node);
      }
      arrays.merge(((ContentVectorNode<?>) node).content, 1, Integer::sum);
    }
  }

  private static Map<Object, Object> snapshotArrays(AbstractVectorNode<?> root) {
    final Map<Object, Object> arrays = new IdentityHashMap<>();
    final List<AbstractVectorNode<?>> pending = new ArrayList<>(List.of(root));
    while (!pending.isEmpty()) {
      final AbstractVectorNode<?> node = pending.remove(pending.size() - 1);
      if (node instanceof InnerVectorNode) {
        final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
        if (arrays.put(inner.content, inner.content.clone()) == null) {
          for (AbstractVectorNode<?> child : inner.content) {
            pending.add(child);
          }
        }
        if (inner.cumulativeSizes.length > 0) {
          arrays.put(inner.cumulativeSizes, inner.cumulativeSizes.clone());
        }
      } else {
        final Object[] content = ((ContentVectorNode<?>) node).content;
        arrays.put(content, content.clone());
      }
    }
    return arrays;
  }

  static void assertSameShape(
      PersistentRelaxedVector<?> expected, PersistentRelaxedVector<?> actual) {
    assertEquals("length", expected.length, actual.length);
    assertEquals("head length", expected.head.length, actual.head.length);
    assertEquals("tail length", expected.tail.length, actual.tail.length);
    assertEquals("shift", expected.shift, actual.shift);
    assertEquals("tree shape", shapeOf(expected.root), shapeOf(actual.root));
  }

  private static String shapeOf(AbstractVectorNode<?> node) {
    final StringBuilder out = new StringBuilder();
    appendShape(node, out);
    return out.toString();
  }

  private static void appendShape(AbstractVectorNode<?> node, StringBuilder out) {
    if (node instanceof ContentVectorNode) {
      out.append(((ContentVectorNode<?>) node).content.length).append(',');
      return;
    }
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
    out.append(inner.isRegular() ? 'R' : 'X').append(inner.content.length).append('(');
    for (AbstractVectorNode<?> child : inner.content) {
      appendShape(child, out);
    }
    out.append(')');
  }

  private static PersistentRelaxedVector<Integer> viewOf(TransientRelaxedVector<Integer> builder) {
    final Object[] headBuffer = (Object[]) read(HEAD_BUFFER, builder);
    final int headLength = (int) read(HEAD_LENGTH, builder);
    final Object[] tailBuffer = (Object[]) read(TAIL_BUFFER, builder);
    final int tailLength = (int) read(TAIL_LENGTH, builder);
    for (int i = 0; i < headBuffer.length - headLength; i++) {
      assertEquals("stale head slot " + i, null, headBuffer[i]);
    }
    for (int i = tailLength; i < tailBuffer.length; i++) {
      assertEquals("stale tail slot " + i, null, tailBuffer[i]);
    }
    return new PersistentRelaxedVector<>(
        Arrays.copyOfRange(headBuffer, headBuffer.length - headLength, headBuffer.length),
        builder.peekRoot(),
        (int) read(SHIFT, builder),
        (int) read(LENGTH, builder),
        Arrays.copyOf(tailBuffer, tailLength));
  }

  private static Field field(Class<?> type, String name) {
    try {
      final Field field = type.getDeclaredField(name);
      field.setAccessible(true);
      return field;
    } catch (NoSuchFieldException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Object read(Field field, Object target) {
    try {
      return field.get(target);
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(e);
    }
  }
}
