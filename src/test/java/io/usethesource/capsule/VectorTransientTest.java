/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.RandomAccess;
import org.junit.Test;

public class VectorTransientTest {

  @Test
  public void buildersFromSelfConcatLeaveSharedSnapshotsUntouched() {
    Vector.Transient<Integer> seed = Vector.Transient.of();
    List<Integer> block = new ArrayList<>();
    for (int i = 0; i < 4105; i++) {
      seed.pushBack(i);
      if (i >= 7) {
        block.add(i);
      }
    }
    Vector.Immutable<Integer> part = seed.freeze().drop(7);
    Vector.Immutable<Integer> joined = part.concatenate(part);
    List<Integer> original = new ArrayList<>(block);
    original.addAll(block);

    Vector.Transient<Integer> first = joined.asTransient();
    Vector.Transient<Integer> second = joined.asTransient();
    List<Integer> firstExpected = new ArrayList<>(original);
    List<Integer> secondExpected = new ArrayList<>(original);
    first.update(128, -1);
    firstExpected.set(128, -1);
    second.update(block.size() + 128, -2);
    secondExpected.set(block.size() + 128, -2);
    first.update(joined.size() - 1, -3);
    firstExpected.set(joined.size() - 1, -3);
    assertEquals(firstExpected, first);
    assertEquals(secondExpected, second);

    Vector.Immutable<Integer> firstSnapshot = first.freeze();
    Vector.Transient<Integer> reopened = firstSnapshot.asTransient();
    reopened.update(128, -4);
    List<Integer> reopenedExpected = new ArrayList<>(firstExpected);
    reopenedExpected.set(128, -4);
    for (int i = 0; i < 33; i++) {
      reopened.pushBack(i);
      reopenedExpected.add(i);
    }

    assertEquals(reopenedExpected, reopened.freeze());
    assertEquals(firstExpected, firstSnapshot);
    assertEquals(secondExpected, second.freeze());
    assertEquals(original, joined);
    assertEquals(block, part);
  }

  @Test
  public void transientEqualityFollowsListContents() {
    Vector.Transient<Integer> builder = Vector.Transient.of(1, null, 3);
    for (List<Integer> equal :
        Arrays.asList(
            Arrays.asList(1, null, 3),
            Vector.Immutable.of(1, null, 3),
            Vector.Transient.of(1, null, 3))) {
      assertEquals(builder, equal);
      assertEquals(equal, builder);
      assertEquals(equal.hashCode(), builder.hashCode());
    }
    builder.update(1, 2);
    assertNotEquals(builder, Arrays.asList(1, null, 3));
    assertEquals(builder.freeze(), builder);
    assertEquals(Arrays.asList(1, 2, 3).hashCode(), builder.hashCode());
  }

  @Test
  public void transientSubListReflectsTreeAndTailUpdates() {
    Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < 40; i++) {
      builder.pushBack(i);
    }
    List<Integer> slice = builder.subList(30, 34);
    List<Integer> nested = slice.subList(1, 3);
    builder.update(31, null);
    builder.update(32, -1);
    assertEquals(Arrays.asList(30, null, -1, 33), slice);
    assertEquals(Arrays.asList(null, -1), nested);
    assertThrows(UnsupportedOperationException.class, () -> slice.set(0, -2));
    builder.freeze();
    assertEquals(Arrays.asList(null, -1), nested);
  }

  @Test
  public void transientSubListIsRandomAccessAndFailsFastAfterStructuralChange() {
    final Vector.Transient<Integer> builder = Vector.Transient.of(0, 1, 2, 3);
    final List<Integer> view = builder.subList(1, 3);
    final List<Integer> nested = view.subList(0, 1);
    assertTrue("view is RandomAccess", view instanceof RandomAccess);
    assertTrue("nested view is RandomAccess", nested instanceof RandomAccess);
    builder.pushBack(4);
    assertThrows(ConcurrentModificationException.class, () -> view.get(0));
    assertThrows(ConcurrentModificationException.class, () -> nested.get(0));
  }

  @Test
  public void transientPushBackChainEqualsImmutable() {
    final int size = 5_000;
    Vector.Immutable<Integer> immutable = Vector.Immutable.of();
    final Vector.Transient<Integer> transientVector = Vector.Transient.of();

    for (int i = 0; i < size; i++) {
      immutable = immutable.pushBack(i);
      transientVector.pushBack(i);
    }

    assertEquals(immutable, transientVector.freeze());
  }

  @Test
  public void transientUpdateInTreeAndTail() {
    final int size = 100;
    final Vector.Transient<Integer> transientVector = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      transientVector.pushBack(i);
    }
    transientVector.update(0, -1); // in the tree
    transientVector.update(size - 1, -2); // in the tail
    final Vector.Immutable<Integer> frozen = transientVector.freeze();
    assertEquals(Integer.valueOf(-1), frozen.get(0));
    assertEquals(Integer.valueOf(-2), frozen.get(size - 1));
  }

  @Test
  public void transientFrozenRejectsMutation() {
    final Vector.Transient<Integer> transientVector = Vector.Transient.of();
    transientVector.pushBack(1);
    transientVector.freeze();
    assertThrows(IllegalStateException.class, () -> transientVector.pushBack(2));
    assertThrows(IllegalStateException.class, () -> transientVector.update(0, 99));
  }

  @Test
  public void transientPushFrontAndDeleteRoundTrip() {
    final Vector.Transient<Integer> transientVector = Vector.Transient.of();
    for (int i = 0; i < 10; i++) {
      transientVector.pushBack(i);
    }
    transientVector.pushFront(-1);
    transientVector.delete(5);
    final Vector.Immutable<Integer> frozen = transientVector.freeze();
    assertEquals(10, frozen.size());
    assertEquals(Integer.valueOf(-1), frozen.get(0));
    assertEquals(Integer.valueOf(0), frozen.get(1));
    assertEquals(Integer.valueOf(5), frozen.get(5));
  }

  @Test
  public void transientPushBackPreservesOrder() {
    final int size = 100_000;
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      builder.pushBack(i);
    }
    final Vector.Immutable<Integer> frozen = builder.freeze();
    assertEquals(size, frozen.size());
    for (int i = 0; i < size; i += 1009) { // sample to bound the assert count
      assertEquals(Integer.valueOf(i), frozen.get(i));
    }
  }

  @Test
  public void transientUpdatesSurviveFreeze() {
    final int size = 1024;
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      builder.pushBack(i);
    }
    for (int i = 0; i < size; i += 7) {
      builder.update(i, -i);
    }
    final Vector.Immutable<Integer> frozen = builder.freeze();
    for (int i = 0; i < size; i++) {
      final int expected = (i % 7 == 0) ? -i : i;
      assertEquals(Integer.valueOf(expected), frozen.get(i));
    }
  }

  @Test
  public void transientUpdateLeavesSnapshotUnchanged() {
    Vector.Immutable<Integer> snapshot = Vector.Immutable.of();
    for (int i = 0; i < 64; i++) {
      snapshot = snapshot.pushBack(i);
    }
    final Vector.Transient<Integer> builder = snapshot.asTransient();
    builder.update(0, -1);
    assertEquals(Integer.valueOf(0), snapshot.get(0));
    final Vector.Immutable<Integer> after = builder.freeze();
    assertEquals(Integer.valueOf(-1), after.get(0));
  }

  @Test
  public void transientUseAfterFreezeThrowsOnEveryMutator() {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    builder.pushBack(1);
    builder.freeze();
    assertThrows(IllegalStateException.class, () -> builder.pushBack(2));
    assertThrows(IllegalStateException.class, () -> builder.pushFront(2));
    assertThrows(IllegalStateException.class, () -> builder.update(0, 99));
    assertThrows(IllegalStateException.class, () -> builder.insertAt(0, 99));
    assertThrows(IllegalStateException.class, () -> builder.delete(0));
    assertThrows(IllegalStateException.class, () -> builder.freeze());
  }

  @Test
  public void transientCrossThreadAccessThrowsOnEveryMutator() throws Exception {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    builder.pushBack(0);
    final java.util.concurrent.atomic.AtomicReference<Throwable> wrongFailure =
        new java.util.concurrent.atomic.AtomicReference<>();
    final java.util.concurrent.atomic.AtomicInteger illegalStateThrown =
        new java.util.concurrent.atomic.AtomicInteger();
    final Thread other =
        new Thread(() -> {
          final Runnable[] attempts =
              new Runnable[] {
                () -> builder.pushBack(1),
                () -> builder.pushFront(1),
                () -> builder.update(0, 99),
                () -> builder.insertAt(0, 99),
                () -> builder.delete(0),
                () -> builder.freeze(),
              };
          for (Runnable attempt : attempts) {
            try {
              attempt.run();
              wrongFailure.compareAndSet(
                  null, new AssertionError("Cross-thread mutator did not throw"));
            } catch (IllegalStateException expected) {
              illegalStateThrown.incrementAndGet();
            } catch (Throwable unexpected) {
              wrongFailure.compareAndSet(null, unexpected);
            }
          }
        });
    other.start();
    other.join();
    if (wrongFailure.get() != null) {
      throw new AssertionError(
          "Cross-thread Transient access did not behave as documented", wrongFailure.get());
    }
    assertEquals(
        "Every mutator should have thrown IllegalStateException", 6, illegalStateThrown.get());
  }

  @Test
  public void transientPushFrontPreservesRemainingElements() {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < 100; i++) {
      builder.pushBack(i);
    }
    builder.pushFront(-1);
    final Vector.Immutable<Integer> result = builder.freeze();
    assertEquals(101, result.size());
    assertEquals(Integer.valueOf(-1), result.get(0));
    for (int i = 0; i < 100; i++) {
      assertEquals(Integer.valueOf(i), result.get(i + 1));
    }
  }

  @Test
  public void iteratorOnSnapshotUnaffectedByTransientMutation() {
    Vector.Immutable<Integer> snapshot = Vector.Immutable.of();
    for (int i = 0; i < 1000; i++) {
      snapshot = snapshot.pushBack(i);
    }
    final java.util.Iterator<Integer> snapshotIterator = snapshot.iterator();
    // Open a transient and mutate it: the snapshot iterator must walk the original 1000 elements.
    final Vector.Transient<Integer> builder = snapshot.asTransient();
    for (int i = 0; i < 100; i++) {
      builder.update(i, -1);
      builder.pushBack(2000 + i);
    }
    int seen = 0;
    while (snapshotIterator.hasNext()) {
      assertEquals(Integer.valueOf(seen), snapshotIterator.next());
      seen++;
    }
    assertEquals(1000, seen);
  }
}
