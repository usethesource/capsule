/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
import static io.usethesource.capsule.core.PersistentRelaxedVector.BIT_PARTITION_SIZE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

public class PersistentRelaxedVectorHeightTest {

  // Regression threshold for the histories below, not a bound for all half-full trees.
  private static final int EXTRA_LEVELS = 1;

  private static final long[] SEEDS = {0x5EED_0001L, 0x5EED_0002L, 0x5EED_0003L, 0x5EED_0004L};
  private static final int STEPS = 1_200;
  private static final int SIZE_CAP = 40_000;
  private static final int POOL_SIZE = 32;
  private static final int MAX_BATCH = 64;
  private static final int MAX_EDGE_BATCH = 2_048;

  @Rule public final Timeout timeout = Timeout.seconds(300);

  private enum Op {
    PUSH_BACK,
    PUSH_FRONT,
    TAKE,
    DROP,
    SLICE,
    DELETE,
    EDGE_DELETES,
    INSERT_AT,
    CONCATENATE,
    UPDATE,
    BUILDER_EDITS,
    BUILDER_EDGE_DELETES
  }

  private static final class Version {
    final Vector.Immutable<Integer> vector;
    final List<Integer> model;

    Version(Vector.Immutable<Integer> vector, List<Integer> model) {
      this.vector = vector;
      this.model = model;
    }
  }

  static int lowestShift(int treeLength) {
    int shift = 0;
    for (long capacity = BIT_COUNT_OF_INDEX;
        capacity < treeLength;
        capacity <<= BIT_PARTITION_SIZE) {
      shift += BIT_PARTITION_SIZE;
    }
    return shift;
  }

  private static int extraLevels(Vector.Immutable<?> vector) {
    final PersistentRelaxedVector<?> persistent = (PersistentRelaxedVector<?>) vector;
    return (persistent.shift
            - lowestShift(PersistentRelaxedVectorShapeRegressionTest.treeLength(persistent)))
        / BIT_PARTITION_SIZE;
  }

  private static void assertWithinRegressionThreshold(String history, Vector.Immutable<?> vector) {
    final PersistentRelaxedVector<?> persistent = (PersistentRelaxedVector<?>) vector;
    PersistentRelaxedVectorOccupancy.check(persistent);
    final int treeLength = PersistentRelaxedVectorShapeRegressionTest.treeLength(persistent);
    final int threshold = lowestShift(treeLength) + EXTRA_LEVELS * BIT_PARTITION_SIZE;
    assertTrue(
        history
            + ": shift "
            + persistent.shift
            + " for "
            + treeLength
            + " tree elements exceeds the regression threshold "
            + threshold,
        persistent.shift <= threshold);
  }

  private static boolean rootCannotBeLowered(AbstractVectorNode<?> root) {
    if (root instanceof ContentVectorNode) {
      return true;
    }
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) root;
    return inner.content.length > 1
        && (inner.content[0] instanceof ContentVectorNode
            || RelaxedRebalance.subtreeBranchCount(inner) > BIT_COUNT_OF_INDEX);
  }

  private static void assertRootLowered(String history, AbstractVectorNode<?> root) {
    assertTrue(
        history
            + ": the root has one child, or it is above the leaves-parents and its"
            + " children fit into one node",
        rootCannotBeLowered(root));
  }

  private static void assertRootLowered(String history, Vector.Immutable<?> vector) {
    assertWithinRegressionThreshold(history, vector);
    assertRootLowered(history, ((PersistentRelaxedVector<?>) vector).root);
  }

  private static PersistentRelaxedVector<Integer> frozen(Vector.Transient<Integer> builder) {
    return (PersistentRelaxedVector<Integer>) builder.freeze();
  }

  private static AbstractVectorNode<Integer> rootOf(Vector.Transient<Integer> builder) {
    return ((TransientRelaxedVector<Integer>) builder).peekRoot();
  }

  private static int shiftOf(AbstractVectorNode<?> root) {
    int shift = 0;
    for (AbstractVectorNode<?> node = root;
        node instanceof InnerVectorNode;
        node = ((InnerVectorNode<?>) node).content[0]) {
      shift += BIT_PARTITION_SIZE;
    }
    return shift;
  }

  private static void assertBuilderAtSameShift(
      String history, Vector.Immutable<?> persistent, Vector.Transient<Integer> builder) {
    assertEquals(
        history + ": shift of the builder",
        ((PersistentRelaxedVector<?>) persistent).shift,
        shiftOf(rootOf(builder)));
  }

  private static Version pushBackThenPushFront(int pushedBack, int pushedFront) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> model = new ArrayList<>(pushedFront + pushedBack);
    for (int i = 0; i < pushedBack; i++) {
      vector = vector.pushBack(i);
    }
    for (int i = 1; i <= pushedFront; i++) {
      vector = vector.pushFront(-i);
    }
    for (int i = -pushedFront; i < pushedBack; i++) {
      model.add(i);
    }
    return new Version(vector, model);
  }

  private static Version insertBuilt(Random random, int size) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> model = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      final int index = random.nextInt(model.size() + 1);
      vector = vector.insertAt(index, i);
      model.add(index, i);
    }
    return new Version(vector, model);
  }

  private static InnerVectorNode<Integer> repeat(
      AbstractVectorNode<Integer> child, int size, int count) {
    AbstractVectorNode<?>[] children = new AbstractVectorNode<?>[count];
    Arrays.fill(children, child);
    int[] ends = new int[count];
    for (int i = 0; i < count; i++) ends[i] = (i + 1) * size;
    return new InnerVectorNode<>(children, ends);
  }

  @Test
  public void halfFullTreeCanStandTwoLevelsAboveTheMinimum() {
    // A structural example, not a claim about reachability. Sharing keeps the fixture small.
    final int half = BIT_COUNT_OF_INDEX / 2;
    final Object[] items = new Object[half];
    for (int i = 0; i < half; i++) items[i] = i;
    AbstractVectorNode<Integer> node = new ContentVectorNode<>(items);
    int size = half;
    for (int i = 0; i < 5; i++) {
      node = repeat(node, size, half);
      size *= half;
    }

    // The 33 grandchildren do not fit in one node, so root lowering cannot help.
    final int split = half * size;
    final int length = (2 * half + 1) * size;
    final AbstractVectorNode<?>[] children = {
      repeat(node, size, half), repeat(node, size, half + 1)
    };
    final InnerVectorNode<Integer> root =
        new InnerVectorNode<>(children, new int[] {split, length});
    final int shift = shiftOf(root);
    final PersistentRelaxedVector<Integer> source =
        new PersistentRelaxedVector<>(root, shift, length, new Object[0]);
    assertEquals(7 * BIT_PARTITION_SIZE, shift);
    assertEquals(2, extraLevels(source));
    assertRootLowered("33 grandchildren", root);
    final PersistentRelaxedVector<?> lowered = (PersistentRelaxedVector<?>) source.take(2 * split);
    assertEquals(shift - BIT_PARTITION_SIZE, lowered.shift);
    assertEquals(Integer.valueOf(half - 1), lowered.get(2 * split - 1));

    final Vector.Immutable<Integer> cut = source.delete(split - 1);
    assertEquals(length - 1, cut.size());
    assertEquals(Integer.valueOf(0), cut.get(split - 1));
    final Vector.Transient<Integer> builder = source.asTransient();
    builder.update(split, -1);
    final Vector.Immutable<Integer> changed = builder.freeze();
    assertEquals(Integer.valueOf(-1), changed.get(split));
    assertEquals(Integer.valueOf(0), changed.get(0));
    assertEquals(Integer.valueOf(0), source.get(split));
    assertEquals(Integer.valueOf(half - 1), source.get(split - 1));
  }

  @Test
  public void slicesLowerTwoHalfRowsWithoutCopyingLeaves() {
    final int half = BIT_COUNT_OF_INDEX / 2;
    final int span = half * BIT_COUNT_OF_INDEX;
    final AbstractVectorNode<?>[] rows = new AbstractVectorNode<?>[4];
    for (int i = 0; i < rows.length; i++) {
      final Object[] items = new Object[BIT_COUNT_OF_INDEX];
      Arrays.fill(items, i);
      rows[i] = repeat(new ContentVectorNode<>(items), items.length, half);
    }
    final InnerVectorNode<Integer> root =
        new InnerVectorNode<>(rows, new int[] {span, 2 * span, 3 * span, 4 * span});
    final PersistentRelaxedVector<Integer> source =
        new PersistentRelaxedVector<>(root, 2 * BIT_PARTITION_SIZE, 4 * span, new Object[0]);

    // The two-sided cut leaves one item in each buffer.
    final List<List<Integer>> slices =
        Arrays.asList(
            source.take(2 * span), source.subList(span - 1, 3 * span + 1), source.drop(2 * span));
    for (int start = 0; start < slices.size(); start++) {
      final PersistentRelaxedVector<?> slice = (PersistentRelaxedVector<?>) slices.get(start);
      PersistentRelaxedVectorOccupancy.check(slice);
      assertEquals(BIT_PARTITION_SIZE, slice.shift);
      final InnerVectorNode<?> lowered = (InnerVectorNode<?>) slice.root;
      assertEquals(BIT_COUNT_OF_INDEX, lowered.content.length);
      for (int i = 0; i < BIT_COUNT_OF_INDEX; i++) {
        final InnerVectorNode<?> row = (InnerVectorNode<?>) rows[start + i / half];
        assertSame(row.content[i % half], lowered.content[i]);
      }
    }
  }

  @Test
  public void takeAndDeletesOfAPushFrontSourceStayWithinOneExtraLevel() {
    final int[][] pushedBackAndSourceShift = {{32 * 32 + 64, 10}, {32 * 1024 + 32, 15}};
    for (int[] sourceCase : pushedBackAndSourceShift) {
      final int pushedBack = sourceCase[0];
      final Version source = pushBackThenPushFront(pushedBack, 33);
      final String history = pushedBack + " pushBack, 33 pushFront, take(67)";
      assertEquals(
          history + ": shift of the source",
          sourceCase[1],
          ((PersistentRelaxedVector<?>) source.vector).shift);
      final List<Integer> model = new ArrayList<>(source.model.subList(0, 67));
      final Vector.Immutable<Integer> taken = source.vector.take(67);
      assertRootLowered(history, taken);
      assertEquals(history, model, taken);

      Vector.Immutable<Integer> persistent = taken;
      final Vector.Transient<Integer> builder = taken.asTransient();
      for (int i = 0; i < 62; i++) {
        final int index = i < 31 ? 1 : 2;
        persistent = persistent.delete(index);
        builder.delete(index);
        model.remove(index);
        assertWithinRegressionThreshold(history + ", " + (i + 1) + " deletes", persistent);
        assertBuilderAtSameShift(history + ", " + (i + 1) + " deletes", persistent, builder);
      }
      assertEquals(history, Arrays.asList(-33, -1, 31, 32, 33), model);
      assertEquals(history, model, persistent);
      final PersistentRelaxedVector<?> built = frozen(builder);
      assertEquals(history, model, built);
      PersistentRelaxedVectorBuilderInPlaceTest.assertSameShape(
          (PersistentRelaxedVector<?>) persistent, built);
    }
  }

  @Test
  public void dropAndDeletesOfAPushBackSourceStayWithinOneExtraLevel() {
    final Version source = pushBackThenPushFront(32 * 1024 + 96, 0);
    final String history = "32864 pushBack, drop(32718)";
    assertEquals(
        history + ": shift of the source", 15, ((PersistentRelaxedVector<?>) source.vector).shift);
    final List<Integer> model = new ArrayList<>(source.model.subList(32718, 32864));
    Vector.Immutable<Integer> dropped = source.vector.drop(32718);
    assertRootLowered(history, dropped);
    assertEquals(history, model, dropped);
    for (int i = 0; i < 40; i++) {
      final int index = dropped.size() / 2;
      dropped = dropped.delete(index);
      model.remove(index);
      assertWithinRegressionThreshold(history + ", " + (i + 1) + " deletes", dropped);
    }
    assertEquals(history, model, dropped);
  }

  @Test
  public void takeOfASelfConcatenatedSourceRemovesEveryUnneededLevel() {
    Vector.Immutable<Integer> source = pushBackThenPushFront(1024, 0).vector;
    for (int i = 0; i < 20; i++) {
      source = source.concatenate(source);
    }
    for (int i = 1; i <= 33; i++) {
      source = source.pushFront(-i);
    }
    assertEquals("shift of the source", 30, ((PersistentRelaxedVector<?>) source).shift);
    final String history = "2^30 elements, 33 pushFront, take(67)";
    Vector.Immutable<Integer> taken = source.take(67);
    assertRootLowered(history, taken);
    assertEquals(history, BIT_PARTITION_SIZE, ((PersistentRelaxedVector<?>) taken).shift);
    for (int i = 0; i < 62; i++) {
      taken = taken.delete(i < 31 ? 1 : 2);
      assertWithinRegressionThreshold(history + ", " + (i + 1) + " deletes", taken);
    }
    assertEquals(history, Arrays.asList(-33, -1, 31, 32, 33), taken);
  }

  @Test
  public void edgeDeletesFromBothEndsOfTallSourcesStayWithinOneExtraLevel() {
    final Version pushedBack = pushBackThenPushFront(32 * 1024 + 96, 0);
    final Version pushedFront = pushBackThenPushFront(0, 32 * 1024 + 96);
    for (Version source : Arrays.asList(pushedBack, pushedFront)) {
      assertEquals("shift of the source", 15, ((PersistentRelaxedVector<?>) source.vector).shift);
      for (boolean fromBack : new boolean[] {false, true}) {
        drainFromAnEdge(source, fromBack, 100);
      }
    }
  }

  private static void drainFromAnEdge(Version source, boolean fromBack, int remaining) {
    final String history =
        (fromBack ? "deletes at the back of " : "deletes at the front of ")
            + source.vector.size()
            + " elements";
    final List<Integer> model = new ArrayList<>(source.model);
    Vector.Immutable<Integer> persistent = source.vector;
    final Vector.Transient<Integer> builder = source.vector.asTransient();
    int lowered = 0;
    while (model.size() > remaining) {
      final int index = fromBack ? model.size() - 1 : 0;
      final AbstractVectorNode<?> persistentRootBefore =
          ((PersistentRelaxedVector<?>) persistent).root;
      final AbstractVectorNode<Integer> builderRootBefore = rootOf(builder);
      persistent = persistent.delete(index);
      builder.delete(index);
      model.remove(index);
      final String step = history + ", down to " + model.size();
      if (((PersistentRelaxedVector<?>) persistent).root != persistentRootBefore) {
        assertRootLowered(step, persistent);
        lowered++;
      }
      if (rootOf(builder) != builderRootBefore) {
        assertRootLowered(step + " (builder)", rootOf(builder));
      }
      assertBuilderAtSameShift(step, persistent, builder);
    }
    assertTrue(history + ": no delete reached the tree", lowered > 0);
    assertWithinRegressionThreshold(history, persistent);
    assertEquals(history, model, persistent);
    final PersistentRelaxedVector<?> built = frozen(builder);
    assertEquals(history, model, built);
    PersistentRelaxedVectorBuilderInPlaceTest.assertSameShape(
        (PersistentRelaxedVector<?>) persistent, built);
  }

  @Test
  public void edgeDeletesLowerARootWhoseChildrenFillExactlyOneNode() {
    final Vector.Immutable<Integer> source = pushBackThenPushFront(3 * 1024 + 32, 0).vector;
    final Vector.Immutable<Integer> slice = source.drop(511).take(1 + 33 * 32 + 1);
    final PersistentRelaxedVector<?> sliced = (PersistentRelaxedVector<?>) slice;
    assertEquals("head length of the slice", 1, sliced.head.length);
    assertEquals("tail length of the slice", 1, sliced.tail.length);
    assertEquals("shift of the slice", 10, sliced.shift);
    assertEquals(
        "grandchildren of the slice", 33, RelaxedRebalance.subtreeBranchCount(sliced.root));

    final Vector.Immutable<Integer> fromBack =
        slice.delete(slice.size() - 1).delete(slice.size() - 2);
    final Vector.Immutable<Integer> fromFront = slice.delete(0).delete(0);
    final Vector.Transient<Integer> backBuilder = slice.asTransient();
    backBuilder.delete(slice.size() - 1);
    backBuilder.delete(slice.size() - 2);
    final Vector.Transient<Integer> frontBuilder = slice.asTransient();
    frontBuilder.delete(0);
    frontBuilder.delete(0);
    final List<Integer> model = new ArrayList<>(slice);
    for (Vector.Immutable<Integer> lowered : Arrays.asList(fromBack, fromFront)) {
      final PersistentRelaxedVector<?> result = (PersistentRelaxedVector<?>) lowered;
      assertWithinRegressionThreshold("exact fit", result);
      assertEquals(
          "tree length", 1024, PersistentRelaxedVectorShapeRegressionTest.treeLength(result));
      assertEquals("shift after the edge delete", BIT_PARTITION_SIZE, result.shift);
      assertTrue("Regular root of full leaves", ((InnerVectorNode<?>) result.root).isRegular());
    }
    assertEquals(model.subList(0, model.size() - 2), fromBack);
    assertEquals(model.subList(2, model.size()), fromFront);
    PersistentRelaxedVectorBuilderInPlaceTest.assertSameShape(
        (PersistentRelaxedVector<?>) fromBack, frozen(backBuilder));
    PersistentRelaxedVectorBuilderInPlaceTest.assertSameShape(
        (PersistentRelaxedVector<?>) fromFront, frozen(frontBuilder));
  }

  @Test
  public void randomHistoriesStayWithinOneLevelOfTheLowestTree() {
    for (long seed : SEEDS) {
      runHistory(seed);
    }
  }

  private static void runHistory(long seed) {
    final Random random = new Random(seed);
    final List<Version> pool = new ArrayList<>();
    pool.add(pushBackThenPushFront(32 * 1024 + 32, 33));
    pool.add(pushBackThenPushFront(0, 32 * 1024 + 96));
    pool.add(insertBuilt(random, 5_000));
    pool.add(pushBackThenPushFront(1 + random.nextInt(5_000), 0));
    int maxExtraLevels = 0;
    for (int step = 0; step < STEPS; step++) {
      final Version from = pick(random, pool);
      final Op op = Op.values()[random.nextInt(Op.values().length)];
      final String history =
          "seed " + seed + ", step " + step + ", " + op + " on " + from.model.size() + " elements";
      final Version to = apply(op, from, random, pool, history, step);
      assertWithinRegressionThreshold(history, to.vector);
      assertEquals(history, to.model.size(), to.vector.size());
      if (step % 16 == 0 || to.model.size() < 512) {
        assertEquals(history, to.model, to.vector);
      }
      maxExtraLevels = Math.max(maxExtraLevels, extraLevels(to.vector));
      if (pool.size() < POOL_SIZE) {
        pool.add(to);
      } else {
        pool.set(random.nextInt(POOL_SIZE), to);
      }
    }
    assertEquals("seed " + seed + ": largest number of extra levels", EXTRA_LEVELS, maxExtraLevels);
  }

  private static Version pick(Random random, List<Version> pool) {
    Version picked = pool.get(random.nextInt(pool.size()));
    if (random.nextInt(10) < 7) {
      for (int i = 0; i < 2; i++) {
        final Version other = pool.get(random.nextInt(pool.size()));
        if (extraLevels(other.vector) > extraLevels(picked.vector)) {
          picked = other;
        }
      }
    }
    return picked;
  }

  private static Version apply(
      Op op, Version from, Random random, List<Version> pool, String history, int step) {
    final List<Integer> model = new ArrayList<>(from.model);
    final int size = model.size();
    Vector.Immutable<Integer> vector = from.vector;
    switch (op) {
      case PUSH_BACK:
        {
          for (int i = random.nextInt(MAX_BATCH) + 1; i > 0 && model.size() < SIZE_CAP; i--) {
            vector = vector.pushBack(step);
            model.add(step);
          }
          break;
        }
      case PUSH_FRONT:
        {
          for (int i = random.nextInt(MAX_BATCH) + 1; i > 0 && model.size() < SIZE_CAP; i--) {
            vector = vector.pushFront(step);
            model.add(0, step);
          }
          break;
        }
      case TAKE:
        {
          final int count = random.nextInt(size + 1);
          vector = checkedCut(history, vector, vector.take(count));
          model.subList(count, size).clear();
          break;
        }
      case DROP:
        {
          final int count = random.nextInt(size + 1);
          vector = checkedCut(history, vector, vector.drop(count));
          model.subList(0, count).clear();
          break;
        }
      case SLICE:
        {
          final int start = random.nextInt(size + 1);
          final int end = start + random.nextInt(size - start + 1);
          vector = checkedCut(history, vector, vector.drop(start));
          vector = checkedCut(history, vector, vector.take(end - start));
          model.subList(end, size).clear();
          model.subList(0, start).clear();
          break;
        }
      case DELETE:
        {
          for (int i = random.nextInt(MAX_BATCH) + 1; i > 0 && !model.isEmpty(); i--) {
            final int index = random.nextInt(model.size());
            vector = vector.delete(index);
            model.remove(index);
            assertWithinRegressionThreshold(history, vector);
          }
          break;
        }
      case EDGE_DELETES:
        {
          final boolean fromBack = random.nextBoolean();
          for (int i = random.nextInt(MAX_EDGE_BATCH) + 1; i > 0 && !model.isEmpty(); i--) {
            final int index = fromBack ? model.size() - 1 : 0;
            vector = checkedCut(history, vector, vector.delete(index));
            model.remove(index);
          }
          break;
        }
      case INSERT_AT:
        {
          for (int i = random.nextInt(MAX_BATCH) + 1; i > 0 && model.size() < SIZE_CAP; i--) {
            final int index = random.nextInt(model.size() + 1);
            vector = vector.insertAt(index, step);
            model.add(index, step);
          }
          break;
        }
      case CONCATENATE:
        {
          final Version other = pool.get(random.nextInt(pool.size()));
          if (size + other.model.size() <= SIZE_CAP) {
            if (random.nextBoolean()) {
              vector = vector.concatenate(other.vector);
              model.addAll(other.model);
            } else {
              vector = other.vector.concatenate(vector);
              model.addAll(0, other.model);
            }
          }
          break;
        }
      case UPDATE:
        {
          if (size > 0) {
            final int index = random.nextInt(size);
            vector = vector.update(index, -step);
            model.set(index, -step);
          }
          break;
        }
      case BUILDER_EDITS:
        {
          vector = builderRound(history, vector, model, random, step, false);
          break;
        }
      case BUILDER_EDGE_DELETES:
        {
          vector = builderRound(history, vector, model, random, step, true);
          break;
        }
      default:
        throw new AssertionError(op);
    }
    return new Version(vector, model);
  }

  private static Vector.Immutable<Integer> checkedCut(
      String history, Vector.Immutable<Integer> before, Vector.Immutable<Integer> after) {
    assertWithinRegressionThreshold(history, after);
    if (((PersistentRelaxedVector<?>) after).root != ((PersistentRelaxedVector<?>) before).root) {
      assertRootLowered(history, after);
    }
    return after;
  }

  private static Vector.Immutable<Integer> builderRound(
      String history,
      Vector.Immutable<Integer> source,
      List<Integer> model,
      Random random,
      int step,
      boolean edgesOnly) {
    final Vector.Transient<Integer> builder = source.asTransient();
    Vector.Immutable<Integer> persistent = source;
    final boolean fromBack = random.nextBoolean();
    final int edits = edgesOnly ? random.nextInt(MAX_EDGE_BATCH) + 1 : random.nextInt(300) + 1;
    for (int i = 0; i < edits; i++) {
      final int size = model.size();
      final int choice = edgesOnly ? 5 : random.nextInt(7);
      if (choice == 0 && size < SIZE_CAP) {
        builder.pushBack(i);
        persistent = persistent.pushBack(i);
        model.add(i);
      } else if (choice == 1 && size < SIZE_CAP) {
        builder.pushFront(i);
        persistent = persistent.pushFront(i);
        model.add(0, i);
      } else if (choice == 2 && size < SIZE_CAP) {
        final int index = random.nextInt(size + 1);
        builder.insertAt(index, i);
        persistent = persistent.insertAt(index, i);
        model.add(index, i);
      } else if (choice == 3 && size > 0) {
        final int index = random.nextInt(size);
        builder.update(index, -step);
        persistent = persistent.update(index, -step);
        model.set(index, -step);
      } else if (choice == 4 && size > 0) {
        final int index = random.nextInt(size);
        builder.delete(index);
        persistent = persistent.delete(index);
        model.remove(index);
      } else if (size > 0) {
        final boolean back = edgesOnly ? fromBack : random.nextBoolean();
        final int index = back ? size - 1 : 0;
        final AbstractVectorNode<Integer> rootBefore = rootOf(builder);
        builder.delete(index);
        persistent = persistent.delete(index);
        model.remove(index);
        if (rootOf(builder) != rootBefore) {
          assertRootLowered(history + " (builder)", rootOf(builder));
        }
      }
      assertWithinRegressionThreshold(history + ", edit " + i, persistent);
      // Mixed edits can close the mutable edge at a different point.
      // Test the same threshold on its own tree, not the persistent layout.
      int live =
          PersistentRelaxedVectorBuilderInPlaceTest.treeLengthOf(
              (TransientRelaxedVector<?>) builder);
      int shift = shiftOf(rootOf(builder));
      int minimum = lowestShift(live);
      assertTrue(
          history + ", edit " + i + ": builder shift " + shift + " for " + live,
          shift >= minimum && shift <= minimum + EXTRA_LEVELS * BIT_PARTITION_SIZE);
    }
    final PersistentRelaxedVector<Integer> built = frozen(builder);
    PersistentRelaxedVectorBuilderInPlaceTest.assertPublication(
        (PersistentRelaxedVector<Integer>) persistent, built, model);
    return built;
  }
}
