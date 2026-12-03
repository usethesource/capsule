/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.pholser.junit.quickcheck.Property;
import com.pholser.junit.quickcheck.generator.Size;
import com.pholser.junit.quickcheck.runner.JUnitQuickcheck;
import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(JUnitQuickcheck.class)
public class PersistentRelaxedVectorStagedBuilderPropertiesTest {

  public enum Command {
    SWITCH_BUILDER,
    UPDATE_HEAD,
    UPDATE_MIDDLE,
    UPDATE_LAST,
    INSERT_MIDDLE,
    DELETE_MIDDLE,
    PREPEND,
    APPEND,
    PREPEND_33,
    APPEND_33,
    FREEZE,
    REOPEN_LATEST,
    REOPEN_PREVIOUS
  }

  private static final int BLOCK = 1024;
  // One more element than a buffer holds, so each burst flushes a full buffer into the tree.
  private static final int BURST = 33;

  @Property(trials = 80)
  public void stagedEditsMatchIndependentLists(@Size(max = 40) List<Command> commands) {
    replay(commands);
  }

  @Test
  public void sharedEditsAcrossFlushAndFreeze() {
    replay(
        Arrays.asList(
            Command.APPEND,
            Command.UPDATE_HEAD,
            Command.UPDATE_HEAD,
            Command.SWITCH_BUILDER,
            Command.UPDATE_MIDDLE,
            Command.INSERT_MIDDLE,
            Command.FREEZE,
            Command.DELETE_MIDDLE,
            Command.SWITCH_BUILDER,
            Command.PREPEND,
            Command.SWITCH_BUILDER,
            Command.REOPEN_LATEST,
            Command.DELETE_MIDDLE,
            Command.SWITCH_BUILDER,
            Command.FREEZE,
            Command.UPDATE_LAST,
            Command.REOPEN_LATEST,
            Command.UPDATE_HEAD));
  }

  @Test
  public void reopenOlderSnapshotAfterSiblingGrowthAndSplice() {
    replay(
        Arrays.asList(
            Command.UPDATE_HEAD,
            Command.FREEZE, // Save the older snapshot.
            Command.SWITCH_BUILDER,
            Command.APPEND,
            Command.INSERT_MIDDLE,
            Command.FREEZE,
            Command.REOPEN_LATEST,
            Command.DELETE_MIDDLE,
            Command.SWITCH_BUILDER,
            Command.REOPEN_PREVIOUS,
            Command.UPDATE_HEAD,
            Command.SWITCH_BUILDER,
            Command.UPDATE_HEAD,
            Command.FREEZE,
            Command.SWITCH_BUILDER,
            Command.APPEND,
            Command.FREEZE));
  }

  private static void replay(List<Command> commands) {
    // Sharing both halves exposes writes through an alias; the full right tail flushes on append.
    // The shared tree of 2 * BLOCK elements is at shift 10, so a flush can leave its edge pending.
    Vector.Immutable<Integer> block = Vector.Immutable.of();
    List<Integer> values = new ArrayList<>();
    for (int i = 0; i < BLOCK; i++) {
      block = block.pushBack(i);
      values.add(i);
    }
    List<Snapshot> snapshots = new ArrayList<>();
    snapshots.add(new Snapshot(block, values));
    List<Integer> doubled = new ArrayList<>(values);
    doubled.addAll(values);
    Snapshot shared = new Snapshot(block.concatenate(block), doubled);
    snapshots.add(shared);
    Stage[] builders = {new Stage(shared), new Stage(shared)};
    int active = 0;
    checkAll(builders, snapshots);

    for (int step = 0; step < commands.size(); step++) {
      Stage stage = builders[active];
      int middle = stage.expected.size() / 2;
      int last = stage.expected.size() - 1;
      int value =
          -1 - step; // Distinguish every write, including successive edits of the same path.
      switch (commands.get(step)) {
        case SWITCH_BUILDER:
          active = 1 - active;
          break;
        case UPDATE_HEAD:
          stage.update(0, value);
          break;
        case UPDATE_MIDDLE:
          stage.update(middle, value);
          break;
        case UPDATE_LAST:
          stage.update(last, value);
          break;
        case INSERT_MIDDLE:
          stage.edit(
              () -> stage.vector.insertAt(middle, value), () -> stage.expected.add(middle, value));
          break;
        case DELETE_MIDDLE:
          stage.edit(() -> stage.vector.delete(middle), () -> stage.expected.remove(middle));
          break;
        case PREPEND:
          stage.edit(() -> stage.vector.pushFront(value), () -> stage.expected.add(0, value));
          break;
        case APPEND:
          stage.edit(() -> stage.vector.pushBack(value), () -> stage.expected.add(value));
          break;
        case PREPEND_33:
          for (int k = 0; k < BURST; k++) {
            final int item = burstValue(step, k);
            stage.edit(() -> stage.vector.pushFront(item), () -> stage.expected.add(0, item));
          }
          break;
        case APPEND_33:
          for (int k = 0; k < BURST; k++) {
            final int item = burstValue(step, k);
            stage.edit(() -> stage.vector.pushBack(item), () -> stage.expected.add(item));
          }
          break;
        case FREEZE:
          if (stage.closed) {
            assertThrows(IllegalStateException.class, stage.vector::freeze);
          } else {
            snapshots.add(new Snapshot(stage.vector.freeze(), stage.expected));
            stage.closed = true;
          }
          break;
        case REOPEN_LATEST:
        case REOPEN_PREVIOUS:
          // There are always at least two snapshots, even in a shortened command sequence.
          int offset = commands.get(step) == Command.REOPEN_LATEST ? 1 : 2;
          builders[active] = new Stage(snapshots.get(snapshots.size() - offset));
          if (stage.closed) {
            assertThrows(IllegalStateException.class, () -> stage.vector.pushBack(value));
          }
          break;
        default:
          throw new AssertionError(commands.get(step));
      }
      checkAll(builders, snapshots);
    }
  }

  private static int burstValue(int step, int offset) {
    return Integer.MIN_VALUE + step * BURST + offset;
  }

  private static final class Snapshot {
    final Vector.Immutable<Integer> vector;
    final List<Integer> expected;

    Snapshot(Vector.Immutable<Integer> vector, List<Integer> expected) {
      PersistentRelaxedVectorOccupancy.check(vector);
      this.vector = vector;
      this.expected = new ArrayList<>(expected);
    }
  }

  private static final class Stage {
    final Vector.Transient<Integer> vector;
    final List<Integer> expected;
    boolean closed;

    Stage(Snapshot snapshot) {
      vector = snapshot.vector.asTransient();
      expected = new ArrayList<>(snapshot.expected);
    }

    void update(int index, int value) {
      edit(() -> vector.update(index, value), () -> expected.set(index, value));
    }

    void edit(BooleanSupplier mutation, Runnable modelMutation) {
      if (closed) {
        assertThrows(IllegalStateException.class, mutation::getAsBoolean);
      } else {
        assertTrue(mutation.getAsBoolean());
        modelMutation.run();
      }
    }
  }

  private static void checkAll(Stage[] builders, List<Snapshot> snapshots) {
    for (Stage stage : builders) {
      if (!stage.closed) {
        assertContents(stage.expected, stage.vector);
        PersistentRelaxedVectorOccupancy.check(stage.vector);
      }
    }
    for (Snapshot snapshot : snapshots) {
      assertContents(snapshot.expected, snapshot.vector);
    }
  }

  private static void assertContents(List<Integer> expected, Vector<Integer> actual) {
    assertEquals(expected.size(), actual.size());
    for (int i = 0; i < expected.size(); i++) {
      assertEquals(expected.get(i), actual.get(i));
    }
  }
}
