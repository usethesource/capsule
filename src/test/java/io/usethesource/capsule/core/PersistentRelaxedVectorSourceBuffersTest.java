/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.Test;

public class PersistentRelaxedVectorSourceBuffersTest {

  private static final int WIDTH = BIT_COUNT_OF_INDEX;
  private static final int ROWS = 40;
  private static final int HEAD = 5;
  private static final int TAIL = 8;

  private static PersistentRelaxedVector<Object> source(int front, int back) {
    Vector.Immutable<Object> vector = Vector.Immutable.of();
    for (int i = 0; i < back; i++) {
      vector = vector.pushBack(new Object());
    }
    for (int i = 0; i < front; i++) {
      vector = vector.pushFront(new Object());
    }
    return (PersistentRelaxedVector<Object>) vector;
  }

  private static PersistentRelaxedVector<Object> source(int head, int tree, int tail) {
    final PersistentRelaxedVector<Object> source = source(head, tree + tail);
    assertEquals(head, source.head.length);
    assertEquals(tail, source.tail.length);
    return source;
  }

  @Test
  public void freezeSharesEachSourceBufferThatTheBuilderDidNotWrite() {
    final PersistentRelaxedVector<Object> source = source(HEAD, ROWS * WIDTH, TAIL);
    final int size = source.size();
    final int middle = size / 2;
    final int treeEnd = size - TAIL;
    final Object first = source.get(0);
    final Object last = source.get(size - 1);
    assertSharing(
        "update in the tree", source, builder -> builder.update(middle, new Object()), true, true);
    assertSharing(
        "insertAt in the tree",
        source,
        builder -> builder.insertAt(middle, new Object()),
        true,
        true);
    assertSharing("delete in the tree", source, builder -> builder.delete(middle), true, true);
    assertSharing(
        "identical updates in both buffers",
        source,
        builder -> {
          builder.update(0, first);
          builder.update(size - 1, last);
          builder.update(middle, new Object());
        },
        true,
        true);
    assertSharing("pushBack", source, builder -> builder.pushBack(new Object()), true, false);
    assertSharing("pushFront", source, builder -> builder.pushFront(new Object()), false, true);
    assertSharing(
        "insertAt in the tail",
        source,
        builder -> builder.insertAt(size - 2, new Object()),
        true,
        false);
    assertSharing(
        "insertAt in the head", source, builder -> builder.insertAt(2, new Object()), false, true);
    assertSharing(
        "update in the tail",
        source,
        builder -> builder.update(size - 2, new Object()),
        true,
        false);
    assertSharing(
        "update in the head", source, builder -> builder.update(2, new Object()), false, true);
    assertSharing("delete in the tail", source, builder -> builder.delete(size - 2), true, false);
    assertSharing("delete in the head", source, builder -> builder.delete(2), false, true);
    assertSharing(
        "insertAt next to the tail",
        source,
        builder -> builder.insertAt(treeEnd - 3, new Object()),
        true,
        false);
    assertSharing(
        "delete next to the head", source, builder -> builder.delete(HEAD + 3), false, true);
  }

  @Test
  public void freezeSharesTheOppositeBufferAfterDeletingTheOnlyElementOfABuffer() {
    final PersistentRelaxedVector<Object> source = source(1, ROWS * WIDTH, 1);
    assertSharing(
        "delete of the only head element", source, builder -> builder.delete(0), false, true);
    assertSharing(
        "delete of the only tail element",
        source,
        builder -> builder.delete(builder.size() - 1),
        true,
        false);
  }

  @Test
  public void refillingAnEmptyEndKeepsOnlyTheOppositeSourceBuffer() {
    final PersistentRelaxedVector<Object> back = source(0, ROWS * WIDTH, TAIL);
    assertSharing("refill head", back, builder -> builder.delete(0), false, true);
    final PersistentRelaxedVector<Object> front = source(HEAD + ROWS * WIDTH, 0);
    assertEquals(0, front.tail.length);
    assertSharing("refill tail", front, builder -> builder.delete(builder.size() - 1), true, false);
  }

  private static void assertSharing(
      String name,
      PersistentRelaxedVector<Object> source,
      Consumer<Vector.Transient<Object>> edit,
      boolean sharesHead,
      boolean sharesTail) {
    final Vector.Transient<Object> builder = source.asTransient();
    edit.accept(builder);
    final List<Object> expected = new ArrayList<>(builder);
    final PersistentRelaxedVector<Object> frozen =
        (PersistentRelaxedVector<Object>) builder.freeze();
    assertNotSame(name, source, frozen);
    assertEquals(name + ": head shared", sharesHead, frozen.head == source.head);
    assertEquals(name + ": tail shared", sharesTail, frozen.tail == source.tail);
    assertEquals(name, expected, frozen);
    PersistentRelaxedVectorOccupancy.check(frozen);
  }

  @Test
  public void builderReleasesBufferElementsDeletedAtTheEnds() throws ReflectiveOperationException {
    assertReleased(
        HEAD,
        ROWS * WIDTH,
        TAIL,
        builder -> {
          for (int i = 1; i < HEAD; i++) {
            builder.delete(0);
          }
          for (int i = 1; i < TAIL; i++) {
            builder.delete(builder.size() - 1);
          }
        });
  }

  @Test
  public void builderReleasesTheOnlyElementOfEachBuffer() throws ReflectiveOperationException {
    assertReleased(
        1,
        ROWS * WIDTH,
        1,
        builder -> {
          builder.delete(0);
          builder.delete(builder.size() - 1);
        });
  }

  @Test
  public void builderReleasesBufferElementsThatUpdatesReplace()
      throws ReflectiveOperationException {
    assertReleased(
        HEAD,
        ROWS * WIDTH,
        TAIL,
        builder -> {
          for (int i = 0; i < HEAD; i++) {
            builder.update(i, new Object());
          }
          for (int i = builder.size() - TAIL; i < builder.size(); i++) {
            builder.update(i, new Object());
          }
        });
  }

  @Test
  public void builderReleasesFlushedBufferElementsThatUpdatesReplace()
      throws ReflectiveOperationException {
    // Each loop ends with a flush, so the updates replace source elements in the tree.
    final int size = HEAD + ROWS * WIDTH + TAIL;
    assertReleased(
        HEAD,
        ROWS * WIDTH,
        TAIL,
        builder -> {
          for (int i = TAIL; i <= WIDTH; i++) {
            builder.pushBack(new Object());
          }
          replace(builder, size - TAIL, size);
        });
    assertReleased(
        HEAD,
        ROWS * WIDTH,
        TAIL,
        builder -> {
          for (int i = HEAD; i <= WIDTH; i++) {
            builder.pushFront(new Object());
          }
          replace(builder, WIDTH - HEAD + 1, WIDTH + 1);
        });
    assertReleased(
        HEAD,
        ROWS * WIDTH,
        TAIL,
        builder -> {
          for (int i = TAIL; i <= WIDTH; i++) {
            builder.insertAt(builder.size() - 1, new Object());
          }
          replace(builder, size - TAIL, size - 1);
        });
    assertReleased(
        HEAD,
        ROWS * WIDTH,
        TAIL,
        builder -> {
          for (int i = HEAD; i <= WIDTH; i++) {
            builder.insertAt(1, new Object());
          }
          replace(builder, WIDTH - HEAD + 2, WIDTH + 1);
        });
  }

  private static void replace(Vector.Transient<Object> builder, int from, int to) {
    for (int i = from; i < to; i++) {
      builder.update(i, new Object());
    }
  }

  @Test
  public void frozenBuilderReleasesBothFullSourceBuffers() throws ReflectiveOperationException {
    assertReleased(
        WIDTH,
        ROWS * WIDTH,
        WIDTH,
        builder -> {
          while (!builder.isEmpty()) {
            builder.delete(0);
          }
        });
  }

  @Test
  public void builderReleasesElementsWhenDeletingDownToOne() throws ReflectiveOperationException {
    assertReleased(
        WIDTH,
        ROWS * WIDTH,
        WIDTH,
        builder -> {
          while (builder.size() > 1) {
            builder.delete(builder.size() > 2 ? 1 : 0);
          }
        });
  }

  private static void assertReleased(
      int head, int tree, int tail, Consumer<Vector.Transient<Object>> edit)
      throws ReflectiveOperationException {
    final PersistentRelaxedVector<Object> source = source(head, tree, tail);
    final TransientRelaxedVector<Object> builder =
        (TransientRelaxedVector<Object>) source.asTransient();
    edit.accept(builder);
    final Set<Object> removed = Collections.newSetFromMap(new IdentityHashMap<>());
    removed.addAll(source);
    for (Object element : builder) {
      removed.remove(element);
    }
    assertFalse(removed.isEmpty());
    assertReleased(builder, removed);
    final PersistentRelaxedVector<Object> frozen =
        (PersistentRelaxedVector<Object>) builder.freeze();
    assertEquals(builder, frozen);
    assertReleased(builder, removed);
    assertReleased(frozen.root, removed);
    assertReleased(frozen.head, removed);
    assertReleased(frozen.tail, removed);
  }

  private static void assertReleased(TransientRelaxedVector<Object> builder, Set<Object> removed)
      throws ReflectiveOperationException {
    // Inspect unused slots too. Reclamation by the collector is not part of the contract.
    assertNull(field(builder, "unchangedSource"));
    for (String name : List.of("originalHead", "originalTail", "headBuffer", "tailBuffer")) {
      final Object[] buffer = (Object[]) field(builder, name);
      if (buffer != null) {
        assertReleased(buffer, removed);
      }
    }
    assertReleased(builder.peekRoot(), removed);
  }

  private static Object field(TransientRelaxedVector<?> builder, String name)
      throws ReflectiveOperationException {
    final Field field = TransientRelaxedVector.class.getDeclaredField(name);
    field.setAccessible(true);
    return field.get(builder);
  }

  private static void assertReleased(AbstractVectorNode<?> node, Set<Object> removed) {
    if (node instanceof ContentVectorNode) {
      assertReleased(((ContentVectorNode<?>) node).content, removed);
    } else {
      for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
        assertReleased(child, removed);
      }
    }
  }

  private static void assertReleased(Object[] buffer, Set<Object> removed) {
    for (Object element : buffer) {
      assertFalse(removed.contains(element));
    }
  }
}
