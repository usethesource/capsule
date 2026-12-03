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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.Spliterator;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

public class PersistentRelaxedVectorTransientLifecycleTest {

  private static final int OWNERSHIP_CHECK_INTERVAL = 25;
  private static final int MAX_BUILDER_SIZE = 6_000;

  private static final Field INNER_MUTATOR = field(InnerVectorNode.class, "mutator");
  private static final Field LEAF_MUTATOR = field(ContentVectorNode.class, "mutator");
  private static final Field TRANSIENT_MUTATOR = field(TransientRelaxedVector.class, "mutator");
  private static final Field TRANSIENT_HEAD_BUFFER =
      field(TransientRelaxedVector.class, "headBuffer");
  private static final Field TRANSIENT_HEAD_LENGTH =
      field(TransientRelaxedVector.class, "headLength");
  private static final Field TRANSIENT_TAIL_BUFFER =
      field(TransientRelaxedVector.class, "tailBuffer");
  private static final Field TRANSIENT_TAIL_LENGTH =
      field(TransientRelaxedVector.class, "tailLength");
  private static final Field TRANSIENT_SHIFT = field(TransientRelaxedVector.class, "shift");
  private static final Field TRANSIENT_LENGTH = field(TransientRelaxedVector.class, "length");

  @Rule public final Timeout timeout = Timeout.seconds(120);

  // Skip billions of writes. Access inherited modCount through the subclass without opening
  // java.util.
  private static VarHandle counter(String name) throws ReflectiveOperationException {
    return MethodHandles.privateLookupIn(TransientRelaxedVector.class, MethodHandles.lookup())
        .findVarHandle(TransientRelaxedVector.class, name, int.class);
  }

  @Test
  public void treeCounterRolloverRetargetsLiveCursors() throws ReflectiveOperationException {
    final int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    Vector.Immutable<Integer> source = Vector.Immutable.of();
    for (int i = 0; i <= 3 * width; i++) {
      source = source.pushBack(i);
    }
    final TransientRelaxedVector<Integer> builder =
        (TransientRelaxedVector<Integer>) source.asTransient();
    builder.update(2 * width, -1); // Own the root, but not the first leaf.
    final AbstractVectorNode<Integer> root = builder.peekRoot();
    final List<Integer> view = builder.subList(0, 2);
    final ListIterator<Integer> iterator = builder.listIterator();
    final Spliterator<Integer> spliterator = builder.spliterator();
    assertEquals(Integer.valueOf(0), iterator.next());
    assertTrue(spliterator.tryAdvance(element -> assertEquals(Integer.valueOf(0), element)));

    // Two more writes restore the count of one seen by both cursors.
    counter("treeEdits").set(builder, -1);
    builder.update(1, -2);
    builder.update(1, -3);
    assertSame(root, builder.peekRoot());
    assertEquals(Integer.valueOf(-3), iterator.next());
    assertTrue(spliterator.tryAdvance(element -> assertEquals(Integer.valueOf(-3), element)));
    assertEquals(Arrays.asList(0, -3), view);
    assertEquals(Integer.valueOf(1), source.get(1));
  }

  @Test
  public void bulkTraversalSeesTreeCounterRolloverInCallback() throws ReflectiveOperationException {
    final VarHandle edits = counter("treeEdits");
    Vector.Immutable<Integer> source = Vector.Immutable.of();
    for (int i = 0; i <= PersistentRelaxedVector.BIT_COUNT_OF_INDEX; i++) {
      source = source.pushBack(i);
    }
    final Vector.Transient<Integer> builder = source.asTransient();
    final List<Integer> seen = new ArrayList<>();
    builder
        .spliterator()
        .forEachRemaining(item -> {
          seen.add(item);
          if (item == 0) {
            edits.set(builder, -1);
            builder.update(1, -1);
          }
        });
    assertEquals(source.update(1, -1), seen);
  }

  @Test
  public void structuralCounterRolloverInvalidatesViews() throws ReflectiveOperationException {
    final Vector.Transient<Integer> builder = Vector.Immutable.of(1, 2).asTransient();
    final ListIterator<Integer> iterator = builder.listIterator();
    final Spliterator<Integer> spliterator = builder.spliterator();
    final Spliterator<Integer> prefix = spliterator.trySplit();
    final List<Integer> view = builder.subList(0, 2);
    final List<Integer> nested = view.subList(1, 2);

    counter("modCount").set(builder, -2);
    builder.pushFront(3);
    builder.delete(2);
    assertThrows(ConcurrentModificationException.class, iterator::next);
    assertThrows(ConcurrentModificationException.class, () -> prefix.tryAdvance(element -> {}));
    assertThrows(
        ConcurrentModificationException.class, () -> spliterator.tryAdvance(element -> {}));
    assertThrows(ConcurrentModificationException.class, view::size);
    assertThrows(ConcurrentModificationException.class, () -> nested.get(0));
    assertEquals(Arrays.asList(3, 1), builder.subList(0, 2));
  }

  @Test
  public void freezeSealsACopyAndKeepsTheLiveTreeForAnEarlierIterator() {
    final int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    final int row = width * width;
    final Vector.Transient<Integer> source = Vector.Transient.of();
    for (int i = 0; i < width * row + width; i++) {
      source.pushBack(i);
    }
    // Thin rows let the seal of the pending edge lower the frozen tree by one level.
    Vector.Immutable<Integer> thinned = source.freeze();
    for (int r = width - 2; r >= 0; r--) {
      for (int k = 0; k < 4 * width; k++) {
        thinned = thinned.delete(r * row + 100);
      }
    }
    final TransientRelaxedVector<Integer> builder =
        (TransientRelaxedVector<Integer>) thinned.asTransient();
    for (int i = 1; i <= width + 1; i++) {
      builder.pushBack(-i);
    }
    assertEquals(
        "pending edge",
        "TAIL",
        String.valueOf(PersistentRelaxedVectorOccupancy.pendingOf(builder)));
    final List<Integer> model = new ArrayList<>(builder);
    // The iterator keeps its shift and moves to the live root after a tree write.
    final ListIterator<Integer> iterator = builder.listIterator(1);
    assertEquals(model.get(1), iterator.next());
    builder.update(2, Integer.MIN_VALUE);
    model.set(2, Integer.MIN_VALUE);
    final AbstractVectorNode<Integer> liveRoot = builder.peekRoot();
    final int liveShift = (int) read(TRANSIENT_SHIFT, builder);

    final PersistentRelaxedVector<Integer> frozen =
        (PersistentRelaxedVector<Integer>) builder.freeze();
    assertTrue(
        "frozen shift " + frozen.shift + ", live shift " + liveShift, frozen.shift < liveShift);
    assertSame("live root after freeze", liveRoot, builder.peekRoot());
    assertEquals("live shift after freeze", liveShift, (int) read(TRANSIENT_SHIFT, builder));
    for (int i = 2; i < model.size(); i++) {
      assertEquals("iterator at " + i, model.get(i), iterator.next());
    }
    assertFalse(iterator.hasNext());
    assertEquals(model, frozen);
    PersistentRelaxedVectorOccupancy.check(frozen);
  }

  @Test
  public void buildersNeverShareOwnedStateWithSnapshotsOrEachOther() {
    long ownedNodes = 0;
    for (long seed = 1; seed <= 20; seed++) {
      ownedNodes += new Lifecycle(seed).run(300);
    }
    assertTrue("the ownership walk reached no owned node", ownedNodes > 0);
  }

  private static final class Snapshot {
    final Vector.Immutable<Integer> vector;
    final List<Integer> oracle;
    final String origin;
    ListIterator<Integer> iterator;
    int iteratorPosition;

    Snapshot(Vector.Immutable<Integer> vector, List<Integer> oracle, String origin) {
      this.vector = vector;
      this.oracle = new ArrayList<>(oracle);
      this.origin = origin;
    }
  }

  private static final class Builder {
    final TransientRelaxedVector<Integer> vector;
    final List<Integer> oracle;
    final String origin;
    boolean live = true;
    List<Integer> subList;
    int subListFrom;
    int subListTo;

    Builder(TransientRelaxedVector<Integer> vector, List<Integer> oracle, String origin) {
      this.vector = vector;
      this.oracle = new ArrayList<>(oracle);
      this.origin = origin;
    }
  }

  private static final class Lifecycle {

    private final long seed;
    private final Random random;
    private final List<Snapshot> snapshots = new ArrayList<>();
    private final List<Builder> builders = new ArrayList<>();
    private int counter = 1_000_000;
    private long ownedNodes = 0;

    Lifecycle(long seed) {
      this.seed = seed;
      this.random = new Random(seed);
    }

    long run(int steps) {
      int step = 0;
      try {
        final int initialSize = random.nextInt(5) == 0 ? random.nextInt(40) : random.nextInt(3000);
        final Vector.Immutable<Integer> source = build(initialSize);
        final List<Integer> sourceOracle = new ArrayList<>(source);
        retain(source, sourceOracle, "source");
        open(source, sourceOracle, "source");
        open(source, sourceOracle, "source");
        if (random.nextBoolean()) {
          open(source, sourceOracle, "source");
        }
        for (step = 0; step < steps; step++) {
          final List<Builder> live = new ArrayList<>();
          for (Builder builder : builders) {
            if (builder.live) {
              live.add(builder);
            }
          }
          if (live.isEmpty()) {
            final Snapshot snapshot = snapshots.get(random.nextInt(snapshots.size()));
            open(snapshot.vector, snapshot.oracle, "snapshot");
            continue;
          }
          final Builder builder = live.get(random.nextInt(live.size()));
          if (builder.oracle.size() > MAX_BUILDER_SIZE) {
            final Vector.Immutable<Integer> trimmed = builder.vector.freeze().take(3000);
            builder.live = false;
            retain(trimmed, builder.oracle.subList(0, 3000), "trimmed");
            open(trimmed, builder.oracle.subList(0, 3000), "trimmed");
            continue;
          }
          step(builder);
          for (Builder other : builders) {
            if (other.live) {
              sampleBuilder(other);
            }
          }
          for (Snapshot snapshot : snapshots) {
            checkSnapshot(snapshot, false);
          }
          if (step % OWNERSHIP_CHECK_INTERVAL == 0) {
            checkOwnership();
            for (Builder other : builders) {
              if (other.live) {
                checkBuilder(other);
              }
            }
          }
        }
        checkOwnership();
        for (Snapshot snapshot : snapshots) {
          checkSnapshot(snapshot, true);
        }
        for (Builder other : builders) {
          if (other.live) {
            checkBuilder(other);
          }
        }
      } catch (RuntimeException | AssertionError e) {
        throw new AssertionError("seed " + seed + ", step " + step, e);
      }
      return ownedNodes;
    }

    private void step(Builder builder) {
      final int choice = random.nextInt(100);
      final int size = builder.oracle.size();
      if (choice < 35) {
        final int count = 1 + random.nextInt(random.nextBoolean() ? 3 : 70);
        for (int i = 0; i < count; i++) {
          final int value = counter++;
          builder.vector.pushBack(value);
          builder.oracle.add(value);
        }
      } else if (choice < 60 && size > 0) {
        final int base = random.nextInt(size);
        final int repetitions = 1 + random.nextInt(6);
        for (int r = 0; r < repetitions; r++) {
          final int index =
              random.nextInt(3) == 0
                  ? base
                  : Math.min(size - 1, Math.max(0, base + random.nextInt(64) - 32));
          final int value = counter++;
          builder.vector.update(index, value);
          builder.oracle.set(index, value);
        }
      } else if (choice < 68) {
        final int value = counter++;
        builder.vector.pushFront(value);
        builder.oracle.add(0, value);
      } else if (choice < 76) {
        final int index = random.nextInt(size + 1);
        final int value = counter++;
        builder.vector.insertAt(index, value);
        builder.oracle.add(index, value);
      } else if (choice < 82 && size > 0) {
        final int index = random.nextInt(size);
        builder.vector.delete(index);
        builder.oracle.remove(index);
      } else if (choice < 86) {
        rejectOutOfBounds(builder, size);
      } else if (choice < 90) {
        freezeAndReopen(builder, size);
      } else if (choice < 94) {
        builder.subListFrom = random.nextInt(size + 1);
        builder.subListTo = builder.subListFrom + random.nextInt(size - builder.subListFrom + 1);
        builder.subList = builder.vector.subList(builder.subListFrom, builder.subListTo);
      } else if (!snapshots.isEmpty()) {
        final Snapshot snapshot = snapshots.get(random.nextInt(snapshots.size()));
        open(snapshot.vector, snapshot.oracle, "snapshot " + snapshot.origin);
      }

      if (builder.subList != null) {
        // Each step changes size in at most one direction.
        if (builder.oracle.size() != size) {
          assertThrows(ConcurrentModificationException.class, builder.subList::size);
          builder.subList = null;
        } else {
          assertEquals(
              "subList view of " + builder.origin,
              builder.oracle.subList(builder.subListFrom, builder.subListTo),
              new ArrayList<>(builder.subList));
        }
      }
    }

    private void rejectOutOfBounds(Builder builder, int size) {
      final List<Integer> before = new ArrayList<>(builder.oracle);
      switch (random.nextInt(4)) {
        case 0:
          assertThrows(
              IndexOutOfBoundsException.class,
              () -> builder.vector.update(size + random.nextInt(3), -1));
          break;
        case 1:
          assertThrows(
              IndexOutOfBoundsException.class,
              () -> builder.vector.insertAt(size + 1 + random.nextInt(3), -1));
          break;
        case 2:
          assertThrows(
              IndexOutOfBoundsException.class,
              () -> builder.vector.delete(size + random.nextInt(3)));
          break;
        default:
          assertThrows(
              IndexOutOfBoundsException.class,
              () -> builder.vector.update(-1 - random.nextInt(3), -1));
      }
      assertThrows(IndexOutOfBoundsException.class, () -> builder.vector.get(size));
      assertEquals("builder after a rejected operation", before, builder.vector);
    }

    private void freezeAndReopen(Builder builder, int size) {
      final Vector.Immutable<Integer> frozen = builder.vector.freeze();
      builder.live = false;
      retain(frozen, builder.oracle, "freeze(" + builder.origin + ")");
      assertThrows(IllegalStateException.class, () -> builder.vector.pushBack(1));
      assertThrows(IllegalStateException.class, () -> builder.vector.pushFront(1));
      assertThrows(IllegalStateException.class, () -> builder.vector.insertAt(0, 1));
      assertThrows(IllegalStateException.class, () -> builder.vector.freeze());
      if (size > 0) {
        assertThrows(IllegalStateException.class, () -> builder.vector.update(0, 1));
        assertThrows(IllegalStateException.class, () -> builder.vector.delete(0));
        final int index = random.nextInt(size);
        final List<Integer> updated = new ArrayList<>(builder.oracle);
        int value = counter++;
        updated.set(index, value);
        retain(frozen.update(index, value), updated, "frozen.update");
        final List<Integer> inserted = new ArrayList<>(builder.oracle);
        value = counter++;
        inserted.add(index, value);
        retain(frozen.insertAt(index, value), inserted, "frozen.insertAt");
        final List<Integer> deleted = new ArrayList<>(builder.oracle);
        deleted.remove(index);
        retain(frozen.delete(index), deleted, "frozen.delete");
        retain(frozen.take(index), builder.oracle.subList(0, index), "frozen.take");
        retain(frozen.drop(index), builder.oracle.subList(index, size), "frozen.drop");
        final List<Integer> doubled = new ArrayList<>(builder.oracle);
        doubled.addAll(builder.oracle);
        retain(frozen.concatenate(frozen), doubled, "frozen.concatenate(frozen)");
        final int from = random.nextInt(size + 1);
        final int to = from + random.nextInt(size - from + 1);
        retain(
            (Vector.Immutable<Integer>) frozen.subList(from, to),
            builder.oracle.subList(from, to),
            "frozen.subList");
      }
      final int reopened = 1 + random.nextInt(2);
      for (int j = 0; j < reopened; j++) {
        open(frozen, builder.oracle, "reopen(" + builder.origin + ")");
      }
      if (random.nextBoolean()) {
        final List<Integer> doubled = new ArrayList<>(builder.oracle);
        doubled.addAll(builder.oracle);
        open(frozen.concatenate(frozen), doubled, "reopen(" + builder.origin + " twice)");
      }
    }

    private void checkSnapshot(Snapshot snapshot, boolean full) {
      final Vector.Immutable<Integer> vector = snapshot.vector;
      final List<Integer> oracle = snapshot.oracle;
      assertEquals("size of " + snapshot.origin, oracle.size(), vector.size());
      PersistentRelaxedVectorOccupancy.check(vector);
      if (full) {
        assertEquals("contents of " + snapshot.origin, oracle, new ArrayList<>(vector));
        for (int i = 0; i < oracle.size(); i++) {
          assertEquals("get " + i + " of " + snapshot.origin, oracle.get(i), vector.get(i));
        }
        assertTrue("equals of " + snapshot.origin, vector.equals(oracle));
        assertEquals("hashCode of " + snapshot.origin, oracle.hashCode(), vector.hashCode());
      } else {
        for (int k = 0; k < 8 && !oracle.isEmpty(); k++) {
          final int index = random.nextInt(oracle.size());
          assertEquals(
              "get " + index + " of " + snapshot.origin, oracle.get(index), vector.get(index));
        }
      }
      if (snapshot.iterator != null) {
        for (int k = 0; k < 5 && snapshot.iterator.hasNext(); k++) {
          assertEquals(
              "retained iterator of " + snapshot.origin + " at " + snapshot.iteratorPosition,
              oracle.get(snapshot.iteratorPosition),
              snapshot.iterator.next());
          snapshot.iteratorPosition++;
        }
      }
    }

    private void sampleBuilder(Builder builder) {
      assertEquals(
          "size of builder " + builder.origin, builder.oracle.size(), builder.vector.size());
      for (int k = 0; k < 8 && !builder.oracle.isEmpty(); k++) {
        final int index = random.nextInt(builder.oracle.size());
        assertEquals(
            "get " + index + " of builder " + builder.origin,
            builder.oracle.get(index),
            builder.vector.get(index));
      }
    }

    private void checkBuilder(Builder builder) {
      for (int i = 0; i < builder.oracle.size(); i++) {
        assertEquals(
            "get " + i + " of builder " + builder.origin,
            builder.oracle.get(i),
            builder.vector.get(i));
      }
      assertTrue("equals of builder " + builder.origin, builder.vector.equals(builder.oracle));
      if (!builder.oracle.isEmpty()) {
        final Integer last = builder.oracle.get(builder.oracle.size() - 1);
        assertEquals(
            "lastIndexOf in builder " + builder.origin,
            builder.oracle.lastIndexOf(last),
            builder.vector.lastIndexOf(last));
      }
      immutableViewOf(builder.vector).checkInvariants();
      PersistentRelaxedVectorOccupancy.check(builder.vector);
    }

    private void checkOwnership() {
      final Set<Object> liveTokens = Collections.newSetFromMap(new IdentityHashMap<>());
      for (Builder builder : builders) {
        if (builder.live) {
          liveTokens.add(mutatorOf(builder.vector));
        }
      }
      final IdentityHashMap<Object, String> liveArrays = new IdentityHashMap<>();
      for (Builder builder : builders) {
        if (!builder.live) {
          continue;
        }
        final Object own = mutatorOf(builder.vector);
        final IdentityHashMap<Object, Integer> nodes = new IdentityHashMap<>();
        final IdentityHashMap<Object, Integer> arrays = new IdentityHashMap<>();
        walk(builder.vector.peekRoot(), nodes, arrays);
        for (Map.Entry<Object, Integer> entry : nodes.entrySet()) {
          final AbstractVectorNode<?> node = (AbstractVectorNode<?>) entry.getKey();
          final Object token = mutatorOf(node);
          if (token == own) {
            ownedNodes++;
            assertEquals(
                "owned node reached more than once in builder " + builder.origin,
                1,
                (int) entry.getValue());
            assertEquals(
                "owned node shares its array in builder " + builder.origin,
                1,
                (int) arrays.get(contentOf(node)));
            register(liveArrays, contentOf(node), "owned array of " + builder.origin);
          } else {
            assertFalse(
                "builder " + builder.origin + " reaches a node owned by another live builder",
                token != null && liveTokens.contains(token));
          }
        }
        assertFalse(
            "tail buffer of builder " + builder.origin + " is also a tree array",
            arrays.containsKey(tailBufferOf(builder.vector)));
        register(liveArrays, tailBufferOf(builder.vector), "tail buffer of " + builder.origin);
        if (headBufferOf(builder.vector).length > 0) {
          assertFalse(
              "head buffer of builder " + builder.origin + " is also a tree array",
              arrays.containsKey(headBufferOf(builder.vector)));
          register(liveArrays, headBufferOf(builder.vector), "head buffer of " + builder.origin);
        }
      }
      for (Snapshot snapshot : snapshots) {
        final PersistentRelaxedVector<?> vector = (PersistentRelaxedVector<?>) snapshot.vector;
        final IdentityHashMap<Object, Integer> nodes = new IdentityHashMap<>();
        final IdentityHashMap<Object, Integer> arrays = new IdentityHashMap<>();
        walk(vector.root, nodes, arrays);
        for (Object node : nodes.keySet()) {
          final Object token = mutatorOf((AbstractVectorNode<?>) node);
          assertFalse(
              "snapshot " + snapshot.origin + " reaches a node owned by a live builder",
              token != null && liveTokens.contains(token));
        }
        for (Object array : arrays.keySet()) {
          assertFalse(
              "snapshot " + snapshot.origin + " shares " + liveArrays.get(array),
              liveArrays.containsKey(array));
        }
        assertFalse(
            "snapshot " + snapshot.origin + " tail is " + liveArrays.get(vector.tail),
            liveArrays.containsKey(vector.tail));
        assertFalse(
            "snapshot " + snapshot.origin + " head is " + liveArrays.get(vector.head),
            liveArrays.containsKey(vector.head));
      }
    }

    private Vector.Immutable<Integer> build(int size) {
      Vector.Immutable<Integer> vector = Vector.Immutable.of();
      for (int i = 0; i < size; i++) {
        vector = random.nextInt(4) == 0 ? vector.pushFront(counter++) : vector.pushBack(counter++);
      }
      return vector;
    }

    private void retain(Vector.Immutable<Integer> vector, List<Integer> oracle, String origin) {
      final Snapshot snapshot = new Snapshot(vector, oracle, origin);
      if (random.nextInt(3) == 0) {
        snapshot.iterator = vector.listIterator();
      }
      snapshots.add(snapshot);
      if (snapshots.size() > 400) {
        snapshots.remove(random.nextInt(snapshots.size()));
      }
    }

    private void open(Vector.Immutable<Integer> vector, List<Integer> oracle, String origin) {
      final TransientRelaxedVector<Integer> builder =
          (TransientRelaxedVector<Integer>) vector.asTransient();
      builders.add(new Builder(builder, oracle, origin + "#" + builders.size()));
    }
  }

  private static void register(
      IdentityHashMap<Object, String> liveArrays, Object array, String label) {
    final String previous = liveArrays.put(array, label);
    assertNull(label + " is also the " + previous, previous);
  }

  private static void walk(
      AbstractVectorNode<?> node,
      IdentityHashMap<Object, Integer> nodes,
      IdentityHashMap<Object, Integer> arrays) {
    nodes.merge(node, 1, Integer::sum);
    arrays.merge(contentOf(node), 1, Integer::sum);
    if (node instanceof InnerVectorNode) {
      for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
        walk(child, nodes, arrays);
      }
    }
  }

  private static Object contentOf(AbstractVectorNode<?> node) {
    return node instanceof InnerVectorNode
        ? ((InnerVectorNode<?>) node).content
        : ((ContentVectorNode<?>) node).content;
  }

  private static Object mutatorOf(AbstractVectorNode<?> node) {
    return read(node instanceof InnerVectorNode ? INNER_MUTATOR : LEAF_MUTATOR, node);
  }

  private static Object mutatorOf(TransientRelaxedVector<?> builder) {
    return read(TRANSIENT_MUTATOR, builder);
  }

  private static Object[] headBufferOf(TransientRelaxedVector<?> builder) {
    return (Object[]) read(TRANSIENT_HEAD_BUFFER, builder);
  }

  private static Object[] tailBufferOf(TransientRelaxedVector<?> builder) {
    return (Object[]) read(TRANSIENT_TAIL_BUFFER, builder);
  }

  private static PersistentRelaxedVector<Integer> immutableViewOf(
      TransientRelaxedVector<Integer> builder) {
    final Object[] headBuffer = headBufferOf(builder);
    final int headLength = (int) read(TRANSIENT_HEAD_LENGTH, builder);
    return new PersistentRelaxedVector<>(
        Arrays.copyOfRange(headBuffer, headBuffer.length - headLength, headBuffer.length),
        builder.peekRoot(),
        (int) read(TRANSIENT_SHIFT, builder),
        (int) read(TRANSIENT_LENGTH, builder),
        Arrays.copyOf(tailBufferOf(builder), (int) read(TRANSIENT_TAIL_LENGTH, builder)));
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
