/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh;

import io.usethesource.capsule.jmh.api.JmhList;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.infra.Blackhole;

/** Indexed edits and comparison with a list after an insertion and its inverse. */
public class JmhListDeltaBenchmarks extends JmhListBenchmarkState {
  // Only these adapters support both operations.
  @Param({"VF_CAPSULE", "VF_PAGURO"})
  public BenchmarkUtils.ValueFactoryFactory valueFactoryFactory;

  private JmhList testListDeltaDuplicate;

  @Setup
  public void setUp(BenchmarkParams params, HeapLayoutState heapLayout) {
    prepareLists(valueFactoryFactory);
    if (params.getBenchmark().endsWith(".timeEqualsDeltaDuplicate")) {
      final int index = cachedIndices[0];
      testListDeltaDuplicate = testList.insertAt(index, cachedNumbers[0]).delete(index);
      requireDerivedFrom("insertAt and delete", testList, testListDeltaDuplicate);
    }
    heapLayout.finishSetup();
  }

  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeInsertAt(Blackhole bh) {
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.insertAt(cachedIndices[i], cachedNumbers[i]));
    }
  }

  @Benchmark
  @OperationsPerInvocation(CACHED_NUMBERS_SIZE)
  public void timeDelete(Blackhole bh) {
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      bh.consume(testList.delete(cachedIndices[i]));
    }
  }

  @Benchmark
  public boolean timeEqualsDeltaDuplicate() {
    return testList.equals(testListDeltaDuplicate);
  }
}
