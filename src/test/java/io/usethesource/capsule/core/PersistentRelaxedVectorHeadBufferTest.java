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
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.List;
import java.util.ListIterator;
import org.junit.Test;

public class PersistentRelaxedVectorHeadBufferTest {

  private static final int WIDTH = BIT_COUNT_OF_INDEX;

  private static final class Shape {
    final String name;
    final PersistentRelaxedVector<Integer> vector;
    final List<Integer> expected;

    Shape(String name, PersistentRelaxedVector<Integer> vector, List<Integer> expected) {
      this.name = name;
      this.vector = vector;
      this.expected = expected;
    }
  }

  private static int next = 0;

  private static Shape shape(int front, int back) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < back; i++) {
      final int value = next++;
      vector = vector.pushBack(value);
      expected.add(value);
    }
    for (int i = 0; i < front; i++) {
      final int value = next++;
      vector = vector.pushFront(value);
      expected.add(0, value);
    }
    final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
    assertValid("front=" + front + " back=" + back, result);
    return new Shape(
        "front="
            + front
            + " back="
            + back
            + " head="
            + result.head.length
            + " tree="
            + treeLength(result)
            + " tail="
            + result.tail.length,
        result,
        expected);
  }

  private static void assertValid(String name, Vector.Immutable<?> vector) {
    try {
      PersistentRelaxedVectorOccupancy.check(vector);
    } catch (IllegalStateException | AssertionError e) {
      throw new AssertionError(name + ": " + e.getMessage(), e);
    }
  }

  private static int treeLength(PersistentRelaxedVector<?> vector) {
    return vector.length - vector.head.length - vector.tail.length;
  }

  private static List<Shape> shapes() {
    final List<Shape> shapes = new ArrayList<>();
    for (int front : new int[] {0, 1, WIDTH - 1, WIDTH, WIDTH + 1, 3 * WIDTH + 5}) {
      for (int back : new int[] {0, 1, WIDTH, WIDTH + 1, 2 * WIDTH + 7, WIDTH * WIDTH + 3}) {
        if (front + back > 0) {
          shapes.add(shape(front, back));
        }
      }
    }
    return shapes;
  }

  private static int[] boundaries(PersistentRelaxedVector<?> vector) {
    final int head = vector.head.length;
    final int tailOffset = vector.length - vector.tail.length;
    return new int[] {
      0,
      head - 1,
      head,
      head + 1,
      tailOffset - 1,
      tailOffset,
      tailOffset + 1,
      vector.length - 1,
      vector.length
    };
  }

  @Test
  public void pushFrontFillsHeadBeforeFlushingFullLeaves() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 1; i <= 3 * WIDTH + 1; i++) {
      vector = vector.pushFront(i);
      final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
      assertValid("pushFront x " + i, result);
      assertEquals("head length after " + i, (i - 1) % WIDTH + 1, result.head.length);
      assertEquals("tree length after " + i, (i - 1) / WIDTH * WIDTH, treeLength(result));
      assertEquals(0, result.tail.length);
    }
  }

  @Test
  public void getAndIterateAcrossHeadTreeAndTail() {
    for (Shape shape : shapes()) {
      final PersistentRelaxedVector<Integer> vector = shape.vector;
      assertEquals(shape.name, shape.expected.size(), vector.size());
      for (int i = 0; i < shape.expected.size(); i++) {
        assertEquals(shape.name + " get " + i, shape.expected.get(i), vector.get(i));
      }
      assertEquals(shape.name, shape.expected, new ArrayList<>(vector));
      assertEquals(shape.name, shape.expected.hashCode(), vector.hashCode());
      assertTrue(shape.name, vector.equals(shape.expected));
    }
  }

  @Test
  public void listIteratorStartsAndTurnsAtSegmentBoundaries() {
    for (Shape shape : shapes()) {
      for (int start : boundaries(shape.vector)) {
        if (start < 0 || start > shape.expected.size()) {
          continue;
        }
        final ListIterator<Integer> actual = shape.vector.listIterator(start);
        final ListIterator<Integer> expected = shape.expected.listIterator(start);
        for (int step = 0; step < 3 * WIDTH && expected.hasNext(); step++) {
          assertEquals(shape.name + " next from " + start, expected.next(), actual.next());
        }
        while (expected.hasPrevious()) {
          assertEquals(
              shape.name + " previous from " + start, expected.previous(), actual.previous());
        }
        assertEquals(shape.name, expected.hasPrevious(), actual.hasPrevious());
      }
    }
  }

  @Test
  public void updateOnEachSideOfSegmentBoundaries() {
    for (Shape shape : shapes()) {
      for (int index : boundaries(shape.vector)) {
        if (index < 0 || index >= shape.expected.size()) {
          continue;
        }
        final List<Integer> expected = new ArrayList<>(shape.expected);
        expected.set(index, -1);
        final PersistentRelaxedVector<Integer> updated =
            (PersistentRelaxedVector<Integer>) shape.vector.update(index, -1);
        assertValid(shape.name + " update " + index, updated);
        assertEquals(shape.name + " update " + index, expected, updated);
        assertEquals(shape.name + " original after update " + index, shape.expected, shape.vector);
      }
    }
  }

  @Test
  public void takeAndDropAtSegmentBoundaries() {
    for (Shape shape : shapes()) {
      final int size = shape.expected.size();
      for (int count : boundaries(shape.vector)) {
        final int clamped = Math.max(0, Math.min(count, size));
        final PersistentRelaxedVector<Integer> taken =
            (PersistentRelaxedVector<Integer>) shape.vector.take(count);
        assertValid(shape.name + " take " + count, taken);
        assertEquals(shape.name + " take " + count, shape.expected.subList(0, clamped), taken);
        final PersistentRelaxedVector<Integer> dropped =
            (PersistentRelaxedVector<Integer>) shape.vector.drop(count);
        assertValid(shape.name + " drop " + count, dropped);
        assertEquals(shape.name + " drop " + count, shape.expected.subList(clamped, size), dropped);
      }
    }
  }

  @Test
  public void subListAcrossSegmentBoundaries() {
    for (Shape shape : shapes()) {
      for (int from : boundaries(shape.vector)) {
        for (int to : boundaries(shape.vector)) {
          if (from < 0 || to > shape.expected.size() || from > to) {
            continue;
          }
          assertEquals(
              shape.name + " subList " + from + "," + to,
              shape.expected.subList(from, to),
              shape.vector.subList(from, to));
        }
      }
    }
  }

  @Test
  public void indexSearchesSeeEverySegment() {
    for (Shape shape : shapes()) {
      for (int index : boundaries(shape.vector)) {
        if (index < 0 || index >= shape.expected.size()) {
          continue;
        }
        final Integer probe = shape.expected.get(index);
        assertEquals(shape.name + " indexOf " + probe, index, shape.vector.indexOf(probe));
        assertEquals(shape.name + " lastIndexOf " + probe, index, shape.vector.lastIndexOf(probe));
      }
      final Vector.Immutable<Integer> duplicated =
          shape.vector.update(0, -7).update(shape.expected.size() - 1, -7);
      assertEquals(shape.name, 0, duplicated.indexOf(-7));
      assertEquals(shape.name, shape.expected.size() - 1, duplicated.lastIndexOf(-7));
      assertEquals(shape.name, -1, shape.vector.indexOf(-8));
      assertEquals(shape.name, -1, shape.vector.lastIndexOf(-8));
    }
  }

  @Test
  public void concatenateEveryPairOfShapes() {
    final List<Shape> shapes = shapes();
    for (Shape left : shapes) {
      for (Shape right : shapes) {
        final PersistentRelaxedVector<Integer> joined =
            (PersistentRelaxedVector<Integer>) left.vector.concatenate(right.vector);
        assertValid(left.name + " ++ " + right.name, joined);
        final List<Integer> expected = new ArrayList<>(left.expected);
        expected.addAll(right.expected);
        assertEquals(left.name + " ++ " + right.name, expected, joined);
        for (int i = 0; i < expected.size(); i++) {
          assertEquals(
              left.name + " ++ " + right.name + " get " + i, expected.get(i), joined.get(i));
        }
      }
    }
  }

  @Test
  public void concatenateSmallOperandFlushesOnlyFullLeaves() {
    for (Shape large : shapes()) {
      if (treeLength(large.vector) == 0) {
        continue;
      }
      for (int small : new int[] {1, WIDTH - 1, WIDTH, WIDTH + 1, 2 * WIDTH}) {
        final Shape chunk = shape(small / 2, small - small / 2);
        assertEquals(0, treeLength(chunk.vector));
        final PersistentRelaxedVector<Integer> appended =
            (PersistentRelaxedVector<Integer>) large.vector.concatenate(chunk.vector);
        final PersistentRelaxedVector<Integer> prepended =
            (PersistentRelaxedVector<Integer>) chunk.vector.concatenate(large.vector);
        assertEquals(
            large.name + " + " + small,
            treeLength(large.vector) % WIDTH,
            treeLength(appended) % WIDTH);
        assertEquals(
            small + " + " + large.name,
            treeLength(large.vector) % WIDTH,
            treeLength(prepended) % WIDTH);
        assertSame(large.vector.head, appended.head);
        assertSame(large.vector.tail, prepended.tail);
      }
    }
  }

  @Test
  public void serializationRoundTripOfEveryHeadShape() throws Exception {
    for (Shape shape : shapes()) {
      final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
      try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
        out.writeObject(shape.vector);
      }
      final PersistentRelaxedVector<Integer> copy;
      try (java.io.ObjectInputStream in =
          new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
        copy = (PersistentRelaxedVector<Integer>) in.readObject();
      }
      assertValid(shape.name + " deserialized", copy);
      assertEquals(shape.name, shape.expected, copy);
      assertEquals(shape.name, shape.expected.get(0), copy.get(0));
    }
  }

  @Test
  public void transientPushFrontFlushesFullHeadLeaves() {
    for (Shape shape : shapes()) {
      final Vector.Transient<Integer> builder = shape.vector.asTransient();
      final List<Integer> expected = new ArrayList<>(shape.expected);
      for (int i = 0; i < 2 * WIDTH + 3; i++) {
        builder.pushFront(-i);
        expected.add(0, -i);
        assertEquals(
            shape.name + " transient get 0 after " + i, Integer.valueOf(-i), builder.get(0));
      }
      for (int i = 0; i < expected.size(); i++) {
        assertEquals(shape.name + " transient get " + i, expected.get(i), builder.get(i));
      }
      assertEquals(shape.name, expected, new ArrayList<>(builder));
      assertEquals(shape.name, expected.lastIndexOf(-1), builder.lastIndexOf(-1));
      assertEquals(
          shape.name,
          expected.indexOf(shape.expected.get(0)),
          builder.indexOf(shape.expected.get(0)));
      final PersistentRelaxedVector<Integer> frozen =
          (PersistentRelaxedVector<Integer>) builder.freeze();
      assertValid(shape.name + " frozen", frozen);
      assertEquals(shape.name, expected, frozen);
      assertEquals(shape.name, shape.expected, shape.vector);
      assertEquals(
          shape.name,
          (2 * WIDTH + 3 + shape.vector.head.length - 1) % WIDTH + 1,
          frozen.head.length);
    }
  }

  @Test
  public void transientIndexSearchesSeeEverySegment() {
    for (Shape shape : shapes()) {
      for (int pushed : new int[] {0, 1, 3, WIDTH}) {
        final Vector.Transient<Integer> builder = shape.vector.asTransient();
        final List<Integer> expected = new ArrayList<>(shape.expected);
        for (int i = 0; i < pushed; i++) {
          builder.pushFront(-10 - i);
          expected.add(0, -10 - i);
        }
        final String name = shape.name + " pushFront x " + pushed;
        for (int i = 0; i < expected.size(); i++) {
          final Integer probe = expected.get(i);
          assertEquals(name + " transient indexOf " + probe, i, builder.indexOf(probe));
          assertEquals(name + " transient lastIndexOf " + probe, i, builder.lastIndexOf(probe));
        }
        builder.update(0, -7);
        builder.update(expected.size() - 1, -7);
        assertEquals(name, 0, builder.indexOf(-7));
        assertEquals(name, expected.size() - 1, builder.lastIndexOf(-7));
        assertEquals(name, -1, builder.indexOf(-8));
        assertEquals(name, -1, builder.lastIndexOf(-8));
      }
    }
  }

  @Test
  public void transientUpdatesHeadInPlaceAndKeepsSnapshotsIntact() {
    for (Shape shape : shapes()) {
      final Vector.Transient<Integer> builder = shape.vector.asTransient();
      final List<Integer> expected = new ArrayList<>(shape.expected);
      builder.pushFront(-1);
      expected.add(0, -1);
      for (int index : new int[] {0, 1, shape.vector.head.length, shape.vector.head.length + 1}) {
        if (index < expected.size()) {
          builder.update(index, -2 - index);
          expected.set(index, -2 - index);
        }
      }
      builder.insertAt(1, -100);
      expected.add(1, -100);
      builder.delete(expected.size() - 1);
      expected.remove(expected.size() - 1);
      builder.pushFront(-3);
      expected.add(0, -3);
      assertEquals(shape.name, expected, new ArrayList<>(builder));
      final Vector.Immutable<Integer> frozen = builder.freeze();
      assertValid(shape.name + " frozen", frozen);
      assertEquals(shape.name, expected, frozen);
      assertEquals(shape.name, shape.expected, shape.vector);
    }
  }

  @Test
  public void transientHeadFlushTagsLeafForInPlaceUpdate() {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < 2 * WIDTH + 1; i++) {
      builder.pushFront(i);
    }
    final PersistentRelaxedVector.TransientRelaxedVector<Integer> concreteBuilder =
        (PersistentRelaxedVector.TransientRelaxedVector<Integer>) builder;
    final PersistentRelaxedVector.AbstractVectorNode<Integer> rootBefore =
        concreteBuilder.peekRoot();
    assertTrue(rootBefore instanceof PersistentRelaxedVector.InnerVectorNode);
    final Object[] leavesBefore =
        ((PersistentRelaxedVector.InnerVectorNode<Integer>) rootBefore).content.clone();
    builder.update(1, -1);
    builder.update(WIDTH + 1, -2);
    assertSame(rootBefore, concreteBuilder.peekRoot());
    final Object[] leavesAfter =
        ((PersistentRelaxedVector.InnerVectorNode<Integer>) concreteBuilder.peekRoot()).content;
    for (int i = 0; i < leavesBefore.length; i++) {
      assertSame(leavesBefore[i], leavesAfter[i]);
    }
    final Vector.Immutable<Integer> frozen = builder.freeze();
    assertEquals(Integer.valueOf(-1), frozen.get(1));
    assertEquals(Integer.valueOf(-2), frozen.get(WIDTH + 1));
    final Vector.Transient<Integer> reopened = frozen.asTransient();
    reopened.update(WIDTH + 1, -3);
    assertNotSame(
        rootBefore,
        ((PersistentRelaxedVector.TransientRelaxedVector<Integer>) reopened).peekRoot());
    assertEquals(Integer.valueOf(-2), frozen.get(WIDTH + 1));
  }
}
