/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static org.junit.Assert.assertEquals;

import io.usethesource.capsule.util.stream.CapsuleCollectors;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.Test;

public class VectorCollectorTest {

  private static List<Integer> range(int size) {
    return IntStream.range(0, size).boxed().collect(Collectors.toList());
  }

  @Test
  public void sequentialCollectionKeepsEncounterOrder() {
    for (int size : new int[] {0, 1, 31, 32, 33, 1000, 70_000}) {
      final Vector.Immutable<Integer> vector =
          range(size).stream().collect(CapsuleCollectors.toVector());
      assertEquals(range(size), vector);
    }
    final List<String> withNulls = Arrays.asList("a", null, "b", null);
    assertEquals(withNulls, withNulls.stream().collect(CapsuleCollectors.toVector()));
  }

  @Test
  public void parallelCollectionKeepsEncounterOrder() {
    for (int size : new int[] {0, 1, 1000, 100_000}) {
      final Vector.Immutable<Integer> vector =
          IntStream.range(0, size).parallel().boxed().collect(CapsuleCollectors.toVector());
      assertEquals(range(size), vector);
    }
  }

  private static <A> Vector.Immutable<Integer> combine(
      Collector<Integer, A, Vector.Immutable<Integer>> collector,
      List<Integer> left,
      List<Integer> right) {
    final BiConsumer<A, Integer> accumulator = collector.accumulator();
    final A leftContainer = collector.supplier().get();
    left.forEach(item -> accumulator.accept(leftContainer, item));
    final A rightContainer = collector.supplier().get();
    right.forEach(item -> accumulator.accept(rightContainer, item));
    final BinaryOperator<A> combiner = collector.combiner();
    final Function<A, Vector.Immutable<Integer>> finisher = collector.finisher();
    return finisher.apply(combiner.apply(leftContainer, rightContainer));
  }

  @Test
  public void combinerPlacesTheRightContainerAfterTheLeft() {
    final List<Integer> left = range(40);
    final List<Integer> right = IntStream.range(100, 170).boxed().collect(Collectors.toList());
    final List<Integer> expected = new ArrayList<>(left);
    expected.addAll(right);
    assertEquals(expected, combine(CapsuleCollectors.toVector(), left, right));
  }

  private static <A> Vector.Immutable<Integer> accumulateOnOneThreadFinishOnAnother(
      Collector<Integer, A, Vector.Immutable<Integer>> collector) throws Exception {
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      final List<A> containers =
          worker
              .submit(() -> {
                final List<A> result = new ArrayList<>();
                for (int part = 0; part < 2; part++) {
                  final A container = collector.supplier().get();
                  for (int i = 0; i < 50; i++) {
                    collector.accumulator().accept(container, part * 50 + i);
                  }
                  result.add(container);
                }
                return result;
              })
              .get();
      return collector
          .finisher()
          .apply(collector.combiner().apply(containers.get(0), containers.get(1)));
    } finally {
      worker.shutdownNow();
    }
  }

  @Test
  public void containersMoveBetweenThreads() throws Exception {
    final Vector.Immutable<Integer> vector;
    try {
      vector = accumulateOnOneThreadFinishOnAnother(CapsuleCollectors.toVector());
    } catch (IllegalStateException e) {
      throw new AssertionError(
          "containers filled on a worker thread could not be combined and"
              + " finished on the calling thread: "
              + e.getMessage(),
          e);
    }
    assertEquals(range(100), vector);
  }
}
