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
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.stream.IntStream;
import org.junit.Test;

/** Public Vector operations and their Java List contracts. */
public class VectorSmokeTest {

  @Test
  public void emptyVectorGetThrows() {
    assertThrows(IndexOutOfBoundsException.class, () -> Vector.Immutable.of().get(0));
  }

  @Test
  public void pushFrontAndGet() {
    final int size = 4096;
    final int[] input = IntStream.range(0, size).toArray();

    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int item : input) {
      vector = vector.pushFront(item);
    }

    assertEquals(size, vector.size());
    for (int i = 0; i < size; i++) {
      assertEquals(Integer.valueOf(input[i]), vector.get(size - 1 - i));
    }
  }

  @Test
  public void pushBackAndGet() {
    final int size = 1_048_577; // span 4 trie depths plus tail.
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }

    assertEquals(size, vector.size());
    for (int i = 0; i < size; i += 1009) { // sample to bound assertion count
      assertEquals(Integer.valueOf(i), vector.get(i));
    }
  }

  @Test
  public void updateAcrossTreeTailBoundary() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int item = 0; item < 33; item++) {
      vector = vector.pushBack(item);
    }

    final Vector.Immutable<Integer> updatedTree = vector.update(0, -1);
    assertEquals(Integer.valueOf(-1), updatedTree.get(0));
    assertEquals(Integer.valueOf(32), updatedTree.get(32));

    final Vector.Immutable<Integer> updatedTail = vector.update(32, -2);
    assertEquals(Integer.valueOf(0), updatedTail.get(0));
    assertEquals(Integer.valueOf(-2), updatedTail.get(32));

    // The receiver of update() is untouched.
    assertEquals(Integer.valueOf(0), vector.get(0));
    assertEquals(Integer.valueOf(32), vector.get(32));
  }

  @Test
  public void mixPushFrontAndPushBackAndGet() {
    final int min = -1024;
    final int mid = 0;
    final int max = 1023;
    final int size = max - min + 1;

    final int[] inputPushFront = IntStream.range(min, mid).toArray();
    final int[] reversedFront = reverse(inputPushFront);
    final int[] inputPushBack = IntStream.rangeClosed(mid, max).toArray();

    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int item : inputPushBack) {
      vector = vector.pushBack(item);
    }
    for (int item : reversedFront) {
      vector = vector.pushFront(item);
    }

    assertEquals(size, vector.size());
    final int[] expected =
        IntStream.concat(Arrays.stream(inputPushFront), Arrays.stream(inputPushBack)).toArray();
    for (int i = 0; i < expected.length; i++) {
      assertEquals(Integer.valueOf(expected[i]), vector.get(i));
    }
  }

  @Test
  public void concatenateEmptyWithNonEmpty() {
    final Vector.Immutable<Integer> empty = Vector.Immutable.of();
    final Vector.Immutable<Integer> single = Vector.Immutable.of(1);

    assertEquals(single, empty.concatenate(single));
    assertEquals(single, single.concatenate(empty));
  }

  @Test
  public void iteratorOrderAndSizeAcrossDepths() {
    // Span 4 trie levels (32^3 = 32768 plus tail) plus a few elements.
    final int size = 32_801;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }

    int expected = 0;
    for (Integer item : vector) {
      assertEquals(Integer.valueOf(expected++), item);
    }
    assertEquals(size, expected);
  }

  @Test
  public void listIteratorBidirectional() {
    final int size = 1_000;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    final List<Integer> asList = (List<Integer>) vector;

    final ListIterator<Integer> iterator = asList.listIterator();
    for (int i = 0; i < size; i++) {
      assertTrue(iterator.hasNext());
      assertEquals(i, iterator.nextIndex());
      assertEquals(Integer.valueOf(i), iterator.next());
    }
    assertTrue(iterator.hasPrevious());
    for (int i = size - 1; i >= 0; i--) {
      assertEquals(i, iterator.previousIndex());
      assertEquals(Integer.valueOf(i), iterator.previous());
    }
    assertEquals(false, iterator.hasPrevious());
    assertThrows(java.util.NoSuchElementException.class, iterator::previous);
  }

  @Test
  public void listIteratorStartsAtIndex() {
    final int size = 100;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    final List<Integer> asList = (List<Integer>) vector;

    final ListIterator<Integer> iterator = asList.listIterator(50);
    assertEquals(50, iterator.nextIndex());
    assertEquals(49, iterator.previousIndex());
    assertEquals(Integer.valueOf(50), iterator.next());
    assertEquals(Integer.valueOf(51), iterator.next());

    final ListIterator<Integer> tailIt = asList.listIterator(size);
    assertEquals(false, tailIt.hasNext());
    assertEquals(true, tailIt.hasPrevious());
    assertEquals(Integer.valueOf(size - 1), tailIt.previous());
  }

  @Test
  public void listIteratorMutationThrows() {
    final Vector.Immutable<Integer> vector = Vector.Immutable.of(1, 2, 3);
    final ListIterator<Integer> iterator = ((List<Integer>) vector).listIterator();
    iterator.next();
    assertThrows(UnsupportedOperationException.class, () -> iterator.set(99));
    assertThrows(UnsupportedOperationException.class, () -> iterator.add(99));
    assertThrows(UnsupportedOperationException.class, iterator::remove);
  }

  @Test
  public void subListEqualsArrayListSubList() {
    final int size = 200;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final ArrayList<Integer> reference = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
      reference.add(i);
    }
    final List<Integer> asList = (List<Integer>) vector;

    assertEquals(reference.subList(0, 0), asList.subList(0, 0));
    assertEquals(reference.subList(0, size), asList.subList(0, size));
    assertEquals(reference.subList(33, 99), asList.subList(33, 99));
    assertEquals(reference.subList(size - 5, size), asList.subList(size - 5, size));
  }

  @Test
  public void equalsSymmetricWithArrayListAndLinkedList() {
    final Vector.Immutable<Integer> vector = Vector.Immutable.of(1, 2, 3);
    final ArrayList<Integer> arrayList = new ArrayList<>(Arrays.asList(1, 2, 3));
    final LinkedList<Integer> linkedList = new LinkedList<>(arrayList);

    assertEquals(arrayList, vector);
    assertEquals(vector, arrayList);
    assertEquals(linkedList, vector);
    assertEquals(vector, linkedList);

    assertEquals(arrayList.hashCode(), ((List<Integer>) vector).hashCode());

    assertNotEquals(vector, Arrays.asList(1, 2));
    assertNotEquals(vector, Arrays.asList(1, 2, 3, 4));
  }

  @Test
  public void equalsHandlesNullElements() {
    final Vector.Immutable<Integer> left =
        Vector.Immutable.<Integer>of().pushBack(1).pushBack(null).pushBack(3);
    final Vector.Immutable<Integer> right =
        Vector.Immutable.<Integer>of().pushBack(1).pushBack(null).pushBack(3);
    assertEquals(left, right);
    assertEquals(Arrays.asList(1, null, 3), left);
  }

  @Test
  public void randomUpdatesMatchList() {
    final java.util.Random rng = new java.util.Random(42);
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < 5_000; i++) {
      int value = rng.nextInt();
      vector = vector.pushBack(value);
      expected.add(value);
    }
    for (int i = 0; i < 1_000; i++) {
      int index = rng.nextInt(vector.size());
      int value = rng.nextInt();
      vector = vector.update(index, value);
      expected.set(index, value);
    }
    assertEquals(expected, vector);
  }

  @Test
  public void emptyVectorMatchesEmptyList() {
    final Vector.Immutable<Integer> vector = Vector.Immutable.of();
    assertEquals(0, vector.size());
    assertTrue(vector.isEmpty());
    assertEquals(new ArrayList<Integer>(), vector);
    assertEquals(new ArrayList<Integer>().hashCode(), vector.hashCode());
  }

  @Test
  public void pushBackAndGetMatchArrayList() {
    final int size = 4096;
    final List<Integer> reference = new ArrayList<>();
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      reference.add(i);
      vector = vector.pushBack(i);
    }
    assertEquals(size, vector.size());
    for (int i = 0; i < size; i++) {
      assertEquals(Integer.valueOf(i), vector.get(i));
    }
    assertEquals(reference, vector);
    assertEquals(reference.hashCode(), vector.hashCode());
  }

  @Test
  public void updateLeavesReceiverUnchanged() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < 64; i++) {
      vector = vector.pushBack(i);
    }
    final Vector.Immutable<Integer> updated = vector.update(0, -1);
    assertEquals(Integer.valueOf(-1), updated.get(0));
    assertEquals(Integer.valueOf(0), vector.get(0));
  }

  @Test
  public void equalsAgainstArrayList() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> list = new ArrayList<>();
    for (int i : IntStream.range(0, 100).toArray()) {
      vector = vector.pushBack(i);
      list.add(i);
    }
    assertEquals(vector, list);
    assertEquals(list, vector);
    assertEquals(vector.hashCode(), list.hashCode());

    assertFalse(vector.equals(vector.pushBack(-1)));
  }

  @Test
  public void containsMatchesArrayList() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> reference = new ArrayList<>();
    for (int i = 0; i < 100; i++) {
      vector = vector.pushBack(i);
      reference.add(i);
    }
    for (Integer probe : new Integer[] {0, 50, 99, -1, 100, null}) {
      assertEquals("contains " + probe, reference.contains(probe), vector.contains(probe));
    }
  }

  @Test
  public void indexOfAndLastIndexOfMatchArrayList() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> reference = new ArrayList<>();
    for (int i = 0; i < 50; i++) {
      vector = vector.pushBack(i);
      reference.add(i);
    }
    // Duplicate values for non-trivial first/last asymmetry.
    for (int i = 0; i < 50; i++) {
      vector = vector.pushBack(i);
      reference.add(i);
    }
    for (Integer probe : new Integer[] {0, 25, 49, -1}) {
      assertEquals("indexOf " + probe, reference.indexOf(probe), vector.indexOf(probe));
      assertEquals("lastIndexOf " + probe, reference.lastIndexOf(probe), vector.lastIndexOf(probe));
    }
  }

  @Test
  public void streamCollectsSequentialAndParallelOrder() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> reference = new ArrayList<>();
    for (int i = 0; i < 1024; i++) {
      vector = vector.pushBack(i);
      reference.add(i);
    }
    assertEquals(reference, vector.stream().collect(java.util.stream.Collectors.toList()));
    assertEquals(reference, vector.parallelStream().collect(java.util.stream.Collectors.toList()));
  }

  @Test
  public void readEveryIndexInOrder() {
    final int size = 32_801;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    for (int i = 0; i < size; i++) {
      assertEquals("at " + i, Integer.valueOf(i), vector.get(i));
    }
    for (int i = size - 32; i < size; i++) {
      assertEquals("repeat at " + i, Integer.valueOf(i), vector.get(i));
    }
  }

  @Test
  public void readEveryIndexInReverse() {
    final int size = 4096;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    for (int i = size - 1; i >= 0; i--) {
      assertEquals("rev at " + i, Integer.valueOf(i), vector.get(i));
    }
  }

  @Test
  public void alternateReadsWithReadsNearEnd() {
    final int size = 1_000;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    for (int probe = 0; probe < size; probe += 7) {
      assertEquals(Integer.valueOf(probe), vector.get(probe));
      final int tailIndex = size - 1 - (probe % 32);
      assertEquals(Integer.valueOf(tailIndex), vector.get(tailIndex));
    }
  }

  @Test
  public void readOriginalAndUpdatedVectors() {
    final int size = 1_024;
    Vector.Immutable<Integer> original = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      original = original.pushBack(i);
    }
    assertEquals(Integer.valueOf(100), original.get(100));

    final Vector.Immutable<Integer> updated = original.update(100, -100);

    assertEquals(Integer.valueOf(100), original.get(100));
    assertEquals(Integer.valueOf(-100), updated.get(100));
    assertEquals(Integer.valueOf(99), original.get(99));
    assertEquals(Integer.valueOf(101), original.get(101));
  }

  @Test
  public void readEveryIndexAfterSlicing() {
    final int size = 4_097;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    final Vector.Immutable<Integer> sliced = vector.take(4096).drop(7); // [7..4095]
    for (int i = 0; i < sliced.size(); i++) {
      assertEquals("sliced at " + i, Integer.valueOf(7 + i), sliced.get(i));
    }
  }

  private static int[] reverse(int[] src) {
    final int length = src.length;
    final int[] dst = new int[length];
    for (int i = 0, j = length - 1; i < (length + 1) / 2; i++, j--) {
      dst[i] = src[j];
      dst[j] = src[i];
    }
    return dst;
  }
}
