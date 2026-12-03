/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.lang.reflect.Field;
import java.util.ListIterator;
import org.junit.Test;

/** Ownership and concrete-type checks for the relaxed vector builder. */
public class PersistentRelaxedVectorTransientTest {

  @Test
  public void transientFreezeProducesRelaxedVector() {
    Vector.Transient<Integer> builder = PersistentRelaxedVector.<Integer>of().asTransient();
    for (int i = 0; i < 1000; i++) {
      builder.pushBack(i);
    }
    final Vector.Immutable<Integer> frozen = builder.freeze();
    assertTrue(
        "freeze should return a PersistentRelaxedVector",
        frozen instanceof PersistentRelaxedVector);
    assertEquals(1000, frozen.size());
    for (int i = 0; i < 1000; i++) {
      assertEquals(Integer.valueOf(i), frozen.get(i));
    }
  }

  @Test
  public void reversingOutOfTheHeadSeesTheCurrentTree() {
    int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i <= width * width + width; i++) {
      vector = vector.pushBack(i);
    }
    Vector.Transient<Integer> builder = vector.pushFront(-1).asTransient();
    ListIterator<Integer> cursor = builder.listIterator(2);
    for (int pass = 0; pass < 3; pass++) {
      assertEquals(Integer.valueOf(pass < 2 ? 0 : 42), cursor.previous());
      assertEquals(Integer.valueOf(-1), cursor.previous());
      if (pass == 1) builder.update(1, 42);
      assertEquals(Integer.valueOf(-1), cursor.next());
      assertEquals(Integer.valueOf(pass == 0 ? 0 : 42), cursor.next());
    }
  }

  @Test
  public void liveIteratorReleasesObsoleteParentsWhenSteppingIntoTail() throws Exception {
    final int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    final int treeSize = width * (width + 1);
    final Vector.Transient<Integer> seed = Vector.Transient.of();
    for (int i = 0; i <= treeSize; i++) {
      seed.pushBack(i);
    }

    final Vector.Transient<Integer> builder = seed.freeze().asTransient();
    final ListIterator<Integer> cursor = builder.listIterator(treeSize - 1);
    assertEquals(Integer.valueOf(treeSize - 1), cursor.next());
    final Field parents =
        PersistentRelaxedVector.TrieListIterator.class.getDeclaredField("parents");
    parents.setAccessible(true);
    final Object[] oldPath = ((Object[]) parents.get(cursor)).clone();
    assertTrue("fixture must exercise multiple parent levels", oldPath.length >= 2);

    // The update copies the path that the cursor walked. The next element is in the tail, so
    // reading it moves the cursor without a tree seek.
    builder.update(treeSize - 1, -1);
    assertEquals(Integer.valueOf(treeSize), cursor.next());
    final Object[] newPath = (Object[]) parents.get(cursor);
    for (int i = 0; i < oldPath.length; i++) {
      assertNotNull(oldPath[i]);
      assertNotSame("retained obsolete parent at level " + i, oldPath[i], newPath[i]);
    }
    assertEquals(Integer.valueOf(treeSize), cursor.previous());
    assertEquals(Integer.valueOf(-1), cursor.previous());
  }

  @Test
  public void updateInsideFlushedRangeMutatesInPlace() {
    final Vector.Transient<Integer> handle = PersistentRelaxedVector.<Integer>of().asTransient();
    // Element 65 flushes the second leaf and creates an inner root.
    for (int i = 0; i < 65; i++) {
      handle.pushBack(i);
    }
    final PersistentRelaxedVector.TransientRelaxedVector<Integer> builder =
        (PersistentRelaxedVector.TransientRelaxedVector<Integer>) handle;
    final PersistentRelaxedVector.AbstractVectorNode<Integer> rootBefore = builder.peekRoot();
    assertTrue(rootBefore instanceof PersistentRelaxedVector.InnerVectorNode);
    final PersistentRelaxedVector.InnerVectorNode<?> inner =
        (PersistentRelaxedVector.InnerVectorNode<?>) rootBefore;
    final PersistentRelaxedVector.AbstractVectorNode<?> leafBefore = inner.content[0];

    // Update an element in the trie portion (index 5 lives inside the first flushed leaf).
    handle.update(5, -5);
    assertSame(
        "Root must be reused in place when the mutator matches", rootBefore, builder.peekRoot());
    assertSame(leafBefore, inner.content[0]);

    // A second update in the same leaf should also reuse the spine.
    handle.update(7, -7);
    assertSame("Second in-place update keeps the same root", rootBefore, builder.peekRoot());

    final Vector.Immutable<Integer> frozen = handle.freeze();
    assertEquals(Integer.valueOf(-5), frozen.get(5));
    assertEquals(Integer.valueOf(-7), frozen.get(7));
  }

  @Test
  public void flushBelowOwnedRegularRootReusesRoot() {
    final Vector.Transient<Integer> handle = PersistentRelaxedVector.<Integer>of().asTransient();
    for (int i = 0; i < 1057; i++) {
      handle.pushBack(i);
    }
    final PersistentRelaxedVector.TransientRelaxedVector<Integer> builder =
        (PersistentRelaxedVector.TransientRelaxedVector<Integer>) handle;
    final PersistentRelaxedVector.InnerVectorNode<?> rootBefore =
        (PersistentRelaxedVector.InnerVectorNode<?>) builder.peekRoot();
    assertEquals(2, rootBefore.content.length);
    assertTrue(rootBefore.isRegular());
    final PersistentRelaxedVector.AbstractVectorNode<?> lastChildBefore = rootBefore.content[1];

    for (int i = 1057; i < 1089; i++) {
      handle.pushBack(i);
    }
    assertSame(
        "Flush below an owned Regular root must reuse the root", rootBefore, builder.peekRoot());
    assertNotSame(
        "The flush must replace the root's last child", lastChildBefore, rootBefore.content[1]);

    final PersistentRelaxedVector<Integer> frozen =
        (PersistentRelaxedVector<Integer>) handle.freeze();
    PersistentRelaxedVectorOccupancy.check(frozen);
    assertEquals(1089, frozen.size());
    for (int i = 0; i < 1089; i++) {
      assertEquals(Integer.valueOf(i), frozen.get(i));
    }
  }

  @Test
  public void updateAfterFreezeRebuildsCleanly() {
    final Vector.Transient<Integer> firstBuilder =
        PersistentRelaxedVector.<Integer>of().asTransient();
    for (int i = 0; i < 65; i++) {
      firstBuilder.pushBack(i);
    }
    final Vector.Immutable<Integer> frozen = firstBuilder.freeze();
    final PersistentRelaxedVector<Integer> snapshot = (PersistentRelaxedVector<Integer>) frozen;
    final PersistentRelaxedVector.AbstractVectorNode<Integer> snapshotRoot = snapshot.root;

    // The new builder gets a fresh mutator that the snapshot's spine doesn't recognise; updates
    // must NOT mutate the snapshot in place.
    final Vector.Transient<Integer> newBuilder = frozen.asTransient();
    newBuilder.update(5, -5);
    assertEquals("Snapshot is unmodified by the new builder", Integer.valueOf(5), snapshot.get(5));
    assertSame("Snapshot's root identity is preserved", snapshotRoot, snapshot.root);

    final PersistentRelaxedVector.TransientRelaxedVector<Integer> builder =
        (PersistentRelaxedVector.TransientRelaxedVector<Integer>) newBuilder;
    assertNotSame(
        "Different builder allocated a fresh spine for the update",
        snapshotRoot,
        builder.peekRoot());

    // After this builder's first update, its own spine becomes tagged with its mutator and
    // subsequent updates in the same range must mutate in place.
    final PersistentRelaxedVector.AbstractVectorNode<Integer> ownRoot = builder.peekRoot();
    newBuilder.update(7, -7);
    assertSame(
        "The new builder's own spine tags itself; second update is in-place",
        ownRoot,
        builder.peekRoot());
  }
}
