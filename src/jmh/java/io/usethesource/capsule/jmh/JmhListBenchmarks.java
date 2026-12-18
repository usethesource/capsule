/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh;

import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import io.usethesource.capsule.jmh.api.JmhValueFactory;
import java.util.Random;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.Blackhole;

public class JmhListBenchmarks extends JmhListBenchmarkState {

  @Param({"VF_CAPSULE", "VF_SCALA", "VF_CLOJURE", "VF_CLOJURE_RRB", "VF_BIFURCAN", "VF_PAGURO"})
  public BenchmarkUtils.ValueFactoryFactory valueFactoryFactory;

  private JmhList testListConcatTakeDuplicate;

  /**
   * One cycle of Capsule's 32-element head or tail. The untimed priming push makes the starting
   * size N + 1.
   */
  public static final int PUSH_CHAIN_LENGTH = 32;

  private final int[] dependentIndexKeys = new int[CACHED_NUMBERS_SIZE];
  private final int[] sliceStarts = new int[CACHED_NUMBERS_SIZE];
  private final int[] sliceEnds = new int[CACHED_NUMBERS_SIZE];

  @Setup(Level.Trial)
  public void setUp(BenchmarkParams params, HeapLayoutState heapLayout) {
    if (valueFactoryFactory == BenchmarkUtils.ValueFactoryFactory.VF_CLOJURE_RRB
        && construction == BenchmarkUtils.ListConstruction.PUSH_FRONT
        && params.getBenchmark().endsWith(".timePushBack")) {
      throw new UnsupportedOperationException(
          "Skipped: core.rrb-vector 0.2.1 conj on a catvec-built vector writes into the input's"
              + " shared size table");
    }
    prepareLists(valueFactoryFactory);

    // Prime the measured end once outside the timed chain. Otherwise an append-built Capsule
    // fixture times 32 prepends into an empty head and never pays for a flush (and vice versa).
    if (params.getBenchmark().endsWith(".timePushFront")) {
      testList = testList.pushFront(cachedNumbers[0]);
    } else if (params.getBenchmark().endsWith(".timePushBack")) {
      testList = testList.pushBack(cachedNumbers[0]);
    }

    if (params.getBenchmark().endsWith(".timeHotDependentRandomGet")) {
      for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
        dependentIndexKeys[i] =
            cachedIndices[(i + 1) % CACHED_NUMBERS_SIZE]
                ^ testList.get(cachedIndices[i]).hashCode();
      }
    } else if (params.getBenchmark().endsWith(".timeEqualsConcatTakeDuplicate")) {
      testListConcatTakeDuplicate = testList.concatenate(testListRealDuplicate).take(size);
      requireDerivedFrom("concatenate and take", testList, testListConcatTakeDuplicate);
    } else if (params.getBenchmark().endsWith(".timeSlice")) {
      for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
        final int first = cachedIndices[i];
        final int second = cachedIndices[(i + 1) % CACHED_NUMBERS_SIZE];
        sliceStarts[i] = Math.min(first, second);
        sliceEnds[i] = Math.max(first, second) + 1;
      }
    }

    heapLayout.finishSetup();
  }

  @SuppressWarnings("unused")
  public static final JmhList createTestObject(
      final JmhValueFactory valueFactory,
      final ElementProducer producer,
      final int size,
      final int run) {
    return createTestObject(
        valueFactory, producer, size, run, BenchmarkUtils.ListConstruction.PUSH_BACK);
  }

  // MemoryFootprintProfiler calls this overload reflectively when a benchmark has a construction
  // parameter.
  @SuppressWarnings("unused")
  public static final JmhList createTestObject(
      final JmhValueFactory valueFactory,
      final ElementProducer producer,
      final int size,
      final int run,
      final BenchmarkUtils.ListConstruction construction) {

    final Random rand = new Random(BenchmarkUtils.seedFromSizeAndRun(size, run) + 43);

    final int[] data = BenchmarkUtils.generateTestData(size, rand);

    return createList(valueFactory, producer, data, run, construction);
  }

  /** Amortised cost of one push: each push extends the result of the previous one. */
  @Benchmark
  @OperationsPerInvocation(PUSH_CHAIN_LENGTH)
  public JmhList timePushFront() {
    JmhList result = testList;
    for (int i = 0; i < PUSH_CHAIN_LENGTH; i++) {
      result = result.pushFront(cachedNumbers[i % CACHED_NUMBERS_SIZE]);
    }
    return result;
  }

  /** Amortised cost of one push: each push extends the result of the previous one. */
  @Benchmark
  @OperationsPerInvocation(PUSH_CHAIN_LENGTH)
  public JmhList timePushBack() {
    JmhList result = testList;
    for (int i = 0; i < PUSH_CHAIN_LENGTH; i++) {
      result = result.pushBack(cachedNumbers[i % CACHED_NUMBERS_SIZE]);
    }
    return result;
  }

  @Benchmark
  public void timeConcatenate(Blackhole bh) {
    bh.consume(testList.concatenate(testListRealDuplicate));
  }

  @Benchmark
  public void timeIteration(Blackhole bh) {
    for (JmhValue jmhValue : testList) {
      bh.consume(jmhValue);
    }
  }

  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeHotRandomGet(Blackhole bh) {
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.get(cachedIndices[i]));
    }
  }

  /** Reads adjacent positions near the middle of the list, wrapping for small fixtures. */
  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeHotSequentialGet(Blackhole bh) {
    final int start =
        size <= CACHED_NUMBERS_SIZE ? 0 : Math.min(size / 2, size - CACHED_NUMBERS_SIZE);
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.get((start + i) % size));
    }
  }

  /**
   * Reads the indices of {@link #timeHotRandomGet} in the same order, and computes each index from
   * the element read before it, so the reads cannot overlap.
   */
  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public int timeHotDependentRandomGet() {
    int index = cachedIndices[0];
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      index = dependentIndexKeys[i] ^ testList.get(index).hashCode();
    }
    return index;
  }

  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeUpdate(Blackhole bh) {
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.update(cachedIndices[i], cachedNumbers[i]));
    }
  }

  @Benchmark
  @OperationsPerInvocation(UPDATE_CHAIN_LENGTH)
  public JmhList timeSequentialUpdateChain() {
    final int start =
        size <= UPDATE_CHAIN_LENGTH ? 0 : Math.min(size / 2, size - UPDATE_CHAIN_LENGTH);
    JmhList result = testList;
    for (int i = 0; i < UPDATE_CHAIN_LENGTH; i++) {
      result = result.update((start + i) % size, updateChainNumbers[i]);
    }
    return result;
  }

  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeTake(Blackhole bh) {
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.take(cachedIndices[i]));
    }
  }

  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeDrop(Blackhole bh) {
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.drop(cachedIndices[i]));
    }
  }

  /**
   * Slices from the smaller to the larger of two consecutive cached indices, including both, so
   * that no slice is empty.
   */
  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeSlice(Blackhole bh) {
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.slice(sliceStarts[i], sliceEnds[i]));
    }
  }

  @Benchmark
  public boolean timeEqualsRealDuplicate() {
    return testList.equals(testListRealDuplicate);
  }

  @Benchmark
  public boolean timeEqualsConcatTakeDuplicate() {
    return testList.equals(testListConcatTakeDuplicate);
  }

  /** Measures one complete size-N construction, including finalizing the builder. */
  @Benchmark
  public JmhList timeBuildWithBuilder() {
    final JmhList.Builder builder = valueFactory.listBuilder();
    for (int i = 0; i < size; i++) {
      builder.pushBack(cachedNumbers[i % CACHED_NUMBERS_SIZE]);
    }
    return builder.done();
  }

  /** Builds the same sequence as {@link #timeBuildWithBuilder} by persistent append. */
  @Benchmark
  public JmhList timeBuildWithPushBack() {
    JmhList result = emptyList;
    for (int i = 0; i < size; i++) {
      result = result.pushBack(cachedNumbers[i % CACHED_NUMBERS_SIZE]);
    }
    return result;
  }

  @Benchmark
  public void footprint(Blackhole bh) {
    bh.consume(testList); // no-op returning identity
  }
}
