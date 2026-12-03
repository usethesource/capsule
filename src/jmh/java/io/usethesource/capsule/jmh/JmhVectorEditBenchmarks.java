/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh;

import io.usethesource.capsule.Vector;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/** Snapshot-to-snapshot cost of editing either one slot or a whole leaf, per batch. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
public class JmhVectorEditBenchmarks {
  @Param({"1", "32"})
  public int edits;

  private Vector.Immutable<Integer> source;

  @Setup
  public void setUp(HeapLayoutState heapLayout) {
    source = Vector.Immutable.of();
    for (int i = 0; i < 2048; i++) {
      source = source.pushBack(i);
    }
    heapLayout.finishSetup();
  }

  @Benchmark
  public Vector.Immutable<Integer> immutableBatch() {
    Vector.Immutable<Integer> result = source;
    for (int i = 0; i < edits; i++) {
      result = result.update(1024 + i, -i - 1);
    }
    return result;
  }

  @Benchmark
  public Vector.Immutable<Integer> transientBatch() {
    Vector.Transient<Integer> builder = source.asTransient();
    for (int i = 0; i < edits; i++) {
      builder.update(1024 + i, -i - 1);
    }
    return builder.freeze();
  }
}
