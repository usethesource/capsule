/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.common.collect.testing.ListTestSuiteBuilder;
import com.google.common.collect.testing.TestStringListGenerator;
import com.google.common.collect.testing.features.CollectionFeature;
import com.google.common.collect.testing.features.CollectionSize;
import com.google.common.collect.testing.features.Feature;
import io.usethesource.capsule.Vector;
import java.util.List;
import java.util.function.Function;
import junit.framework.Test;
import junit.framework.TestSuite;
import org.junit.runner.RunWith;
import org.junit.runners.AllTests;

@RunWith(AllTests.class)
public class PersistentRelaxedVectorListContractTest {

  private static final int PADDING_BEFORE = 37;
  private static final int PADDING_AFTER = 33;

  public static Test suite() {
    final TestSuite suite = new TestSuite("Vector");
    suite.addTest(immutable("pushBack, tail only", elements -> tailOnly(pushBack(elements))));
    suite.addTest(immutable("pushFront, head only", elements -> headOnly(pushFront(elements))));
    suite.addTest(
        immutable(
            "of, tail only",
            elements ->
                tailOnly(checked(PersistentRelaxedVectorFactoryTest.immutableOf(elements)))));
    suite.addTest(
        immutable("slice of a concatenation", PersistentRelaxedVectorListContractTest::sliced));
    suite.addTest(
        immutable(
            "slice of a concatenation, head only", elements -> headOnly(slicedHead(elements))));
    suite.addTest(transientOf("pushFront, head only", elements -> headOnly(pushFront(elements))));
    suite.addTest(
        listSuite(
            "transient pushBack",
            elements -> {
              final Vector.Transient<String> builder = Vector.Transient.of();
              for (String element : elements) {
                builder.pushBack(element);
              }
              return builder;
            },
            CollectionFeature.KNOWN_ORDER,
            CollectionFeature.ALLOWS_NULL_VALUES,
            CollectionSize.ANY));
    suite.addTest(
        listSuite(
            "transient of",
            PersistentRelaxedVectorFactoryTest::transientOf,
            CollectionFeature.KNOWN_ORDER,
            CollectionFeature.ALLOWS_NULL_VALUES,
            CollectionSize.ANY));
    suite.addTest(transientSubList("pushBack", PersistentRelaxedVectorListContractTest::pushBack));
    suite.addTest(
        transientSubList("pushFront", PersistentRelaxedVectorListContractTest::pushFront));
    suite.addTest(
        transientSubList(
            "concatenatedSingletons",
            PersistentRelaxedVectorListContractTest::concatenatedSingletons));
    suite.addTest(transientSubList("sliced", PersistentRelaxedVectorListContractTest::sliced));
    suite.addTest(transientSubList("insertAt", PersistentRelaxedVectorListContractTest::insertAt));
    suite.addTest(
        transientSubList("deleteBuilt", PersistentRelaxedVectorListContractTest::deleteBuilt));
    return suite;
  }

  private static Vector.Immutable<String> pushBack(String[] elements) {
    Vector.Immutable<String> vector = Vector.Immutable.of();
    for (String element : elements) {
      vector = vector.pushBack(element);
    }
    return checked(vector);
  }

  private static Vector.Immutable<String> pushFront(String[] elements) {
    Vector.Immutable<String> vector = Vector.Immutable.of();
    for (int i = elements.length - 1; i >= 0; i--) {
      vector = vector.pushFront(elements[i]);
    }
    return checked(vector);
  }

  private static Vector.Immutable<String> concatenatedSingletons(String[] elements) {
    Vector.Immutable<String> vector = Vector.Immutable.of();
    for (String element : elements) {
      vector = vector.concatenate(Vector.Immutable.of(element));
    }
    return checked(vector);
  }

  // Place the window at the end of a full leaf. The split between
  // concatenated values alone does not determine the physical layout.
  private static Vector.Immutable<String> slicedHead(String[] elements) {
    int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    Vector.Immutable<String> left = pushBack(new String[40 * width]);
    String[] right = new String[40 * width];
    int start = width - elements.length;
    System.arraycopy(elements, 0, right, start, elements.length);
    return checked(
        left.concatenate(pushBack(right)).drop(left.size() + start).take(elements.length));
  }

  private static Vector.Immutable<String> sliced(String[] elements) {
    final Vector.Immutable<String> vector =
        filler(1500, "L").concatenate(pushFront(elements)).concatenate(filler(1700, "R"));
    return checked(vector.drop(1500).take(elements.length));
  }

  private static Vector.Immutable<String> insertAt(String[] elements) {
    final int position = 333;
    Vector.Immutable<String> vector = filler(700, "P");
    for (int i = 0; i < elements.length; i++) {
      vector = vector.insertAt(position + i, elements[i]);
    }
    return checked(vector.drop(position).take(elements.length));
  }

  private static Vector.Immutable<String> deleteBuilt(String[] elements) {
    Vector.Immutable<String> vector = Vector.Immutable.of();
    for (String element : elements) {
      vector = vector.pushBack("X").pushBack(element);
    }
    for (int i = 0; i < elements.length; i++) {
      vector = vector.delete(i);
    }
    return checked(vector);
  }

  private static Vector.Immutable<String> filler(int length, String prefix) {
    Vector.Immutable<String> vector = Vector.Immutable.of();
    for (int i = 0; i < length; i++) {
      vector = i % 3 == 0 ? vector.pushFront(prefix + i) : vector.pushBack(prefix + i);
    }
    return vector;
  }

  private static Vector.Immutable<String> tailOnly(Vector.Immutable<String> input) {
    final PersistentRelaxedVector<String> vector = (PersistentRelaxedVector<String>) input;
    assertEquals("head of a tail-only vector", 0, vector.head.length);
    assertEquals("tail of a tail-only vector", vector.length, vector.tail.length);
    return input;
  }

  private static Vector.Immutable<String> headOnly(Vector.Immutable<String> input) {
    final PersistentRelaxedVector<String> vector = (PersistentRelaxedVector<String>) input;
    assertEquals("head of a head-only vector", vector.length, vector.head.length);
    assertEquals("tail of a head-only vector", 0, vector.tail.length);
    return input;
  }

  private static Vector.Immutable<String> windowInTree(
      Vector.Immutable<String> input, int from, int to) {
    final PersistentRelaxedVector<String> vector = (PersistentRelaxedVector<String>) input;
    final int treeEnd = vector.length - vector.tail.length;
    assertTrue(
        "window ["
            + from
            + ", "
            + to
            + ") outside the tree ["
            + vector.head.length
            + ", "
            + treeEnd
            + ")",
        vector.head.length <= from && to <= treeEnd);
    return input;
  }

  private static Vector.Immutable<String> checked(Vector.Immutable<String> vector) {
    PersistentRelaxedVectorOccupancy.check(vector);
    return vector;
  }

  private static String[] padded(String[] elements) {
    final String[] padded = new String[PADDING_BEFORE + elements.length + PADDING_AFTER];
    for (int i = 0; i < PADDING_BEFORE; i++) {
      padded[i] = "before" + i;
    }
    System.arraycopy(elements, 0, padded, PADDING_BEFORE, elements.length);
    for (int i = 0; i < PADDING_AFTER; i++) {
      padded[PADDING_BEFORE + elements.length + i] = "after" + i;
    }
    return padded;
  }

  private static TestSuite immutable(
      String shape, Function<String[], Vector.Immutable<String>> factory) {
    return listSuite(
        shape,
        factory::apply,
        CollectionFeature.KNOWN_ORDER,
        CollectionFeature.ALLOWS_NULL_VALUES,
        CollectionFeature.SERIALIZABLE,
        CollectionSize.ANY);
  }

  private static TestSuite transientOf(
      String shape, Function<String[], Vector.Immutable<String>> factory) {
    return listSuite(
        "transient " + shape,
        elements -> factory.apply(elements).asTransient(),
        CollectionFeature.KNOWN_ORDER,
        CollectionFeature.ALLOWS_NULL_VALUES,
        CollectionSize.ANY);
  }

  private static TestSuite transientSubList(
      String shape, Function<String[], Vector.Immutable<String>> factory) {
    return listSuite(
        shape + ", transient subList over a tree",
        elements ->
            windowInTree(
                    factory.apply(padded(elements)),
                    PADDING_BEFORE,
                    PADDING_BEFORE + elements.length)
                .asTransient()
                .subList(PADDING_BEFORE, PADDING_BEFORE + elements.length),
        CollectionFeature.KNOWN_ORDER,
        CollectionFeature.ALLOWS_NULL_VALUES,
        CollectionSize.ANY);
  }

  private static TestSuite listSuite(
      String name, Function<String[], List<String>> factory, Feature<?>... features) {
    return ListTestSuiteBuilder.using(
            new TestStringListGenerator() {
              @Override
              protected List<String> create(String[] elements) {
                return factory.apply(elements);
              }
            })
        .named(name)
        .withFeatures(features)
        .createTestSuite();
  }
}
