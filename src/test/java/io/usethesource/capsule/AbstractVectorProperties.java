/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.pholser.junit.quickcheck.Property;
import com.pholser.junit.quickcheck.generator.Size;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Objects;
import java.util.Random;
import java.util.stream.IntStream;

/*
 * NOTE: use e.g. @When(seed = 3666151076704776907L) to fix seed for reproducing test run.
 */
public abstract class AbstractVectorProperties<T, CT extends Vector.Immutable<T>> {

  private final int LESS_TRIALS = 100;
  private final int BASE_TRIALS = 1_000;
  private final int MORE_TRIALS = 10_000;

  private final int MAX_SIZE =
      50_000; // selected to be larger than three trie levels (i.e., 32 * 32 * 32)
  // Smaller size cap for some properties; PersistentRelaxedVectorRandomTraceTest covers deep
  // trees.
  private final int MAX_SIZE_FOR_QUADRATIC_TESTS = 256;

  protected abstract Vector.Immutable<T> emptyVector();

  protected abstract void checkInvariants(Vector.Immutable<?> vector);

  private static <T> void assertIndexedContents(List<T> expected, Vector.Immutable<T> actual) {
    assertEquals(expected.size(), actual.size());
    for (int i = 0; i < expected.size(); i++) {
      assertEquals(expected.get(i), actual.get(i));
    }
  }

  private static <T> ArrayList<T> asArrayList(final Vector.Immutable<T> vector) {
    final ArrayList<T> list = new ArrayList<>(vector.size());

    for (T item : vector) {
      list.add(item);
    }

    return list;
  }

  @Property(trials = LESS_TRIALS)
  public void containsAfterPushFront(
      @Size(min = 1, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT initialVector,
      @Size(min = 1, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final ArrayList<T> inputValues) {

    CT testVector = initialVector;

    for (T newValue : inputValues) {
      testVector = (CT) testVector.pushFront(newValue);
    }

    final CT finalTestVector = testVector;
    assertEquals(initialVector.size() + inputValues.size(), finalTestVector.size());

    boolean containsInsertedValues =
        IntStream.range(0, inputValues.size())
            .allMatch(index -> {
              var expected = inputValues.get(index);
              var actual = finalTestVector.get(inputValues.size() - 1 - index);
              return Objects.equals(expected, actual);
            });

    assertTrue("Must contain all inserted values.", containsInsertedValues);
    checkInvariants(finalTestVector);
  }

  @Property(trials = BASE_TRIALS)
  public void containsAfterPushBack(
      @Size(min = 1, max = MAX_SIZE) final CT initialVector,
      @Size(min = 1, max = MAX_SIZE) final ArrayList<T> inputValues) {

    CT testVector = initialVector;

    for (T newValue : inputValues) {
      final CT appended = (CT) testVector.pushBack(newValue);
      testVector = appended;
    }

    final CT finalTestVector = testVector;
    assertEquals(initialVector.size() + inputValues.size(), finalTestVector.size());

    boolean containsInsertedValues =
        IntStream.range(0, inputValues.size())
            .allMatch(index -> {
              var expected = inputValues.get(index);
              var actual = finalTestVector.get(initialVector.size() + index);
              return Objects.equals(expected, actual);
            });

    assertTrue("Must contain all inserted values.", containsInsertedValues);
    checkInvariants(finalTestVector);
  }

  @Property(trials = BASE_TRIALS)
  public void concatenateOneEqualsPushFront(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT initialVector,
      @Size(min = 1, max = 1) final CT singleton) {
    Vector.Immutable<T> resultConcatenate = singleton.concatenate(initialVector);
    Vector.Immutable<T> resultPush = initialVector.pushFront(singleton.get(0));

    assertEquals(resultConcatenate, resultPush);
  }

  @Property(trials = BASE_TRIALS)
  public void concatenateOneEqualsPushBack(
      @Size(min = 0, max = MAX_SIZE) final CT initialVector,
      @Size(min = 1, max = 1) final CT singleton) {
    Vector.Immutable<T> resultConcatenate = initialVector.concatenate(singleton);
    Vector.Immutable<T> resultPush = initialVector.pushBack(singleton.get(0));

    assertEquals(resultConcatenate, resultPush);
  }

  @Property(trials = MORE_TRIALS)
  public void containsAfterConcatenate(
      @Size(min = 0, max = MAX_SIZE) final CT vectorOne,
      @Size(min = 0, max = MAX_SIZE) final CT vectorTwo) {

    final ArrayList<T> left = asArrayList(vectorOne);
    final ArrayList<T> right = asArrayList(vectorTwo);
    final Vector.Immutable<T> result = vectorOne.concatenate(vectorTwo);
    assertEquals(left, vectorOne);
    assertEquals(right, vectorTwo);
    left.addAll(right);
    assertIndexedContents(left, result);
    checkInvariants(result);
  }

  @Property(trials = LESS_TRIALS)
  public void splitShuffleConcatenateRepeat(
      @Size(min = 4, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT inputVector, final int seed) {
    int repetitions = 20;
    int approximateSegments = 4;
    Random rand = new Random(seed);

    Vector.Immutable<T> resultVector = inputVector;
    List<T> expected = asArrayList(inputVector);

    for (int r = 0; r < repetitions; r++) {
      List<Vector.Immutable<T>> segments = new ArrayList<>();
      List<List<T>> expectedSegments = new ArrayList<>();
      List<Integer> order = new ArrayList<>();
      Vector.Immutable<T> remainder = resultVector;
      for (int from = 0; from < expected.size(); ) {
        int length =
            1
                + rand.nextInt(
                    Math.min(
                        expected.size() - from,
                        Math.max(1, expected.size() / approximateSegments)));
        order.add(segments.size());
        segments.add(remainder.take(length));
        expectedSegments.add(expected.subList(from, from + length));
        remainder = remainder.drop(length);
        from += length;
      }

      Collections.shuffle(order, rand);
      resultVector = emptyVector();
      expected = new ArrayList<>(expected.size());
      for (int index : order) {
        resultVector = resultVector.concatenate(segments.get(index));
        expected.addAll(expectedSegments.get(index));
      }
      assertEquals("shuffle round " + r, expected, resultVector);
      checkInvariants(resultVector);
    }
  }

  @Property(trials = LESS_TRIALS)
  public void insertAt(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT vector,
      final int seed,
      final T newItem) {

    final int index = new Random(seed).nextInt(vector.size() + 1);
    final CT result = (CT) vector.insertAt(index, newItem);

    assertEquals(vector.size() + 1, result.size());

    assertEquals(newItem, result.get(index));

    boolean containsValuesBeforeIndex =
        IntStream.range(0, index)
            .allMatch(i -> {
              var expected = vector.get(i);
              var actual = result.get(i);
              return Objects.equals(expected, actual);
            });

    assertTrue("Must contain all inserted values.", containsValuesBeforeIndex);

    boolean containsValuesAfterIndex =
        IntStream.range(index, vector.size())
            .allMatch(i -> {
              var expected = vector.get(i);
              var actual = result.get(i + 1);
              return Objects.equals(expected, actual);
            });

    assertTrue("Must contain all inserted values.", containsValuesAfterIndex);
    checkInvariants(result);
  }

  @Property(trials = BASE_TRIALS)
  public void take(final CT vector, final int seed) {

    final int count = new Random(seed).nextInt(vector.size() + 1);
    final CT result = (CT) vector.take(count);

    assertEquals(count, result.size());

    boolean containsInsertedValues =
        IntStream.range(0, count)
            .allMatch(index -> {
              var expected = vector.get(index);
              var actual = result.get(index);
              return Objects.equals(expected, actual);
            });

    assertTrue("Must contain all inserted values.", containsInsertedValues);
    checkInvariants(result);
  }

  @Property(trials = BASE_TRIALS)
  public void drop(final CT vector, final int seed) {

    final int count = new Random(seed).nextInt(vector.size() + 1);
    final CT result = (CT) vector.drop(count);

    assertEquals(vector.size() - count, result.size());

    boolean containsInsertedValues =
        IntStream.range(0, result.size())
            .allMatch(index -> {
              var expected = vector.get(count + index);
              var actual = result.get(index);
              return Objects.equals(expected, actual);
            });

    assertTrue("Must contain all inserted values.", containsInsertedValues);
    checkInvariants(result);
  }

  @Property(trials = BASE_TRIALS)
  public void update(
      @Size(min = 1, max = MAX_SIZE) final CT vector, final int seed, final T updatedItem) {

    final int index = new Random(seed).nextInt(vector.size());
    final ArrayList<T> expected = asArrayList(vector);
    final Vector.Immutable<T> result = vector.update(index, updatedItem);
    assertEquals(expected, vector);
    expected.set(index, updatedItem);
    assertIndexedContents(expected, result);
    checkInvariants(result);
  }

  @Property(trials = BASE_TRIALS)
  public void iteratorMatchesIndexedAccess(@Size(min = 0, max = MAX_SIZE) final CT vector) {
    int index = 0;
    for (T item : vector) {
      assertEquals("iterator and get(int) must agree at every index", vector.get(index), item);
      index++;
    }
    assertEquals(vector.size(), index);
  }

  @Property(trials = BASE_TRIALS)
  public void listIteratorForwardThenBackwardYieldsSameElements(
      @Size(min = 0, max = MAX_SIZE) final CT vector) {
    final List<T> list = (List<T>) vector;
    final ArrayList<T> forwards = new ArrayList<>(list.size());
    final ListIterator<T> iterator = list.listIterator();
    while (iterator.hasNext()) {
      forwards.add(iterator.next());
    }
    assertEquals(vector.size(), forwards.size());

    final ArrayList<T> backwards = new ArrayList<>(list.size());
    while (iterator.hasPrevious()) {
      backwards.add(iterator.previous());
    }
    Collections.reverse(backwards);
    assertEquals(forwards, backwards);
  }

  @Property(trials = LESS_TRIALS)
  public void listIteratorStartingMidway(
      @Size(min = 1, max = MAX_SIZE) final CT vector, final int seed) {
    final List<T> list = (List<T>) vector;
    final int from = new Random(seed).nextInt(vector.size() + 1);

    final ListIterator<T> iterator = list.listIterator(from);
    assertEquals(from, iterator.nextIndex());
    assertEquals(from - 1, iterator.previousIndex());

    int index = from;
    while (iterator.hasNext()) {
      assertEquals(vector.get(index), iterator.next());
      index++;
    }
    assertEquals(vector.size(), index);

    while (iterator.hasPrevious()) {
      index--;
      assertEquals(vector.get(index), iterator.previous());
    }
    assertEquals(0, index);
  }

  @Property(trials = LESS_TRIALS)
  public void subListMatchesArrayList(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT vector, final int seed) {
    if (vector.size() == 0) {
      assertEquals(Collections.emptyList(), ((List<T>) vector).subList(0, 0));
      return;
    }
    final Random rand = new Random(seed);
    final int from = rand.nextInt(vector.size());
    final int to = from + rand.nextInt(vector.size() - from + 1);

    final List<T> subList = ((List<T>) vector).subList(from, to);
    final ArrayList<T> expected = new ArrayList<>(asArrayList(vector).subList(from, to));

    assertEquals(expected, subList);
    assertEquals(expected.hashCode(), subList.hashCode());
  }

  @Property(trials = BASE_TRIALS)
  public void equalsIsSymmetricWithArrayList(@Size(min = 0, max = MAX_SIZE) final CT vector) {
    final ArrayList<T> arrayList = asArrayList(vector);
    final List<T> asList = (List<T>) vector;
    assertEquals(arrayList, asList);
    assertEquals(asList, arrayList);
    assertEquals(arrayList.hashCode(), asList.hashCode());
  }

  @Property(trials = LESS_TRIALS)
  public void equalsIsSymmetricWithLinkedList(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT vector) {
    final LinkedList<T> linkedList = new LinkedList<>(asArrayList(vector));
    final List<T> asList = (List<T>) vector;
    assertEquals(linkedList, asList);
    assertEquals(asList, linkedList);
    assertEquals(linkedList.hashCode(), asList.hashCode());
  }

  @Property(trials = BASE_TRIALS)
  public void invariantsHoldAfterPushBackChain(
      @Size(min = 0, max = MAX_SIZE) final ArrayList<T> input) {
    Vector.Immutable<T> vector = emptyVector();
    for (T item : input) {
      vector = vector.pushBack(item);
    }
    checkInvariants(vector);
    assertEquals(input.size(), vector.size());
  }

  @Property(trials = LESS_TRIALS)
  public void delete(
      @Size(min = 1, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT vector, final int seed) {
    final int index = new Random(seed).nextInt(vector.size());
    final CT result = (CT) vector.delete(index);

    assertEquals(vector.size() - 1, result.size());

    final ArrayList<T> expected = asArrayList(vector);
    expected.remove(index);
    assertEquals(expected, asArrayList(result));
    checkInvariants(result);
  }

  @Property(trials = BASE_TRIALS)
  public void searchMatchesArrayList(
      @Size(min = 0, max = MAX_SIZE) final CT vector, final int seed) {
    final ArrayList<T> oracle = asArrayList(vector);
    assertSearchMatches(oracle, vector, new Object());
    if (!oracle.isEmpty()) {
      assertSearchMatches(oracle, vector, oracle.get(new Random(seed).nextInt(oracle.size())));
    }
  }

  private static void assertSearchMatches(
      List<?> oracle, Vector.Immutable<?> vector, Object probe) {
    assertEquals(oracle.contains(probe), vector.contains(probe));
    assertEquals(oracle.indexOf(probe), vector.indexOf(probe));
    assertEquals(oracle.lastIndexOf(probe), vector.lastIndexOf(probe));
  }

  @Property(trials = LESS_TRIALS)
  public void streamCollectsToIteratorOrder(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT vector) {
    final List<T> sequential = vector.stream().collect(java.util.stream.Collectors.toList());
    final List<T> parallel = vector.parallelStream().collect(java.util.stream.Collectors.toList());
    assertEquals(asArrayList(vector), sequential);
    assertEquals(asArrayList(vector), parallel);
  }

  @Property(trials = BASE_TRIALS)
  public void transientPushBackEqualsImmutable(
      @Size(min = 0, max = MAX_SIZE) final ArrayList<T> input) {
    Vector.Immutable<T> immutable = emptyVector();
    Vector.Transient<T> transientV = emptyVector().asTransient();
    for (T item : input) {
      immutable = immutable.pushBack(item);
      transientV.pushBack(item);
    }
    final Vector.Immutable<T> frozen = transientV.freeze();
    assertEquals(immutable, frozen);
    checkInvariants(frozen);
  }

  @Property(trials = LESS_TRIALS)
  public void transientPushFrontEqualsImmutable(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final ArrayList<T> input) {
    Vector.Immutable<T> immutable = emptyVector();
    Vector.Transient<T> transientV = emptyVector().asTransient();
    for (T item : input) {
      immutable = immutable.pushFront(item);
      transientV.pushFront(item);
    }
    final Vector.Immutable<T> frozen = transientV.freeze();
    assertEquals(immutable, frozen);
    checkInvariants(frozen);
  }

  @Property(trials = BASE_TRIALS)
  public void transientUpdateEqualsImmutable(
      @Size(min = 1, max = MAX_SIZE) final CT initialVector, final int seed, final T updatedItem) {
    final int index = new Random(seed).nextInt(initialVector.size());
    final Vector.Immutable<T> immutable = initialVector.update(index, updatedItem);
    final Vector.Transient<T> transientV = initialVector.asTransient();
    transientV.update(index, updatedItem);
    final Vector.Immutable<T> frozen = transientV.freeze();
    assertEquals(immutable, frozen);
    checkInvariants(frozen);
  }

  @Property(trials = LESS_TRIALS)
  public void transientInsertAtEqualsImmutable(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT initialVector,
      final int seed,
      final T newItem) {
    final int index = new Random(seed).nextInt(initialVector.size() + 1);
    final Vector.Immutable<T> immutable = initialVector.insertAt(index, newItem);
    final Vector.Transient<T> transientV = initialVector.asTransient();
    transientV.insertAt(index, newItem);
    final Vector.Immutable<T> frozen = transientV.freeze();
    assertEquals(immutable, frozen);
    checkInvariants(frozen);
  }

  @Property(trials = LESS_TRIALS)
  public void transientDeleteEqualsImmutable(
      @Size(min = 1, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT initialVector, final int seed) {
    final int index = new Random(seed).nextInt(initialVector.size());
    final Vector.Immutable<T> immutable = initialVector.delete(index);
    final Vector.Transient<T> transientV = initialVector.asTransient();
    transientV.delete(index);
    final Vector.Immutable<T> frozen = transientV.freeze();
    assertEquals(immutable, frozen);
    checkInvariants(frozen);
  }

  @Property(trials = LESS_TRIALS)
  public void transientFreezeReopenRoundTrip(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final ArrayList<T> firstBatch,
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final ArrayList<T> secondBatch) {
    Vector.Transient<T> transientV = emptyVector().asTransient();
    for (T item : firstBatch) {
      transientV.pushBack(item);
    }
    final Vector.Immutable<T> midSnapshot = transientV.freeze();
    final Vector.Transient<T> reopened = midSnapshot.asTransient();
    for (T item : secondBatch) {
      reopened.pushBack(item);
    }
    final Vector.Immutable<T> finalSnapshot = reopened.freeze();

    Vector.Immutable<T> reference = emptyVector();
    for (T item : firstBatch) reference = reference.pushBack(item);
    for (T item : secondBatch) reference = reference.pushBack(item);

    assertEquals(reference, finalSnapshot);
    checkInvariants(finalSnapshot);
  }

  @Property(trials = LESS_TRIALS)
  public void transientFreezeDoesNotMutateOriginal(
      @Size(min = 0, max = MAX_SIZE) final CT initialVector, final T addedItem) {
    final ArrayList<T> snapshotBefore = asArrayList(initialVector);
    final Vector.Transient<T> transientV = initialVector.asTransient();
    // These pushes move the builder's tail into the tree at least once.
    for (int i = 0; i < 64; i++) {
      transientV.pushBack(addedItem);
    }
    for (int i = 0; i < snapshotBefore.size(); i++) {
      transientV.update(i, addedItem);
    }
    transientV.freeze();
    assertEquals(snapshotBefore.size(), initialVector.size());
    for (int i = 0; i < snapshotBefore.size(); i++) {
      assertEquals(
          "element " + i + " of the original after the builder's pushes and updates",
          snapshotBefore.get(i),
          initialVector.get(i));
    }
  }

  @Property(trials = LESS_TRIALS)
  public void serializationRoundTripPreservesContent(
      @Size(min = 0, max = MAX_SIZE_FOR_QUADRATIC_TESTS) final CT vector) throws Exception {
    final java.io.ByteArrayOutputStream byteSink = new java.io.ByteArrayOutputStream();
    try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(byteSink)) {
      out.writeObject(vector);
    }
    final Object deserialized;
    try (java.io.ObjectInputStream in =
        new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(byteSink.toByteArray()))) {
      deserialized = in.readObject();
    }
    assertEquals(vector, deserialized);
    assertEquals(vector.hashCode(), deserialized.hashCode());
    @SuppressWarnings("unchecked")
    final Vector.Immutable<T> roundTripped = (Vector.Immutable<T>) deserialized;
    assertEquals(asArrayList(vector), asArrayList(roundTripped));
    checkInvariants(roundTripped);
  }
}
