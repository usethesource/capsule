/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.Map;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Immutable {@code __putAll} of one trie into another for the operand shapes of
 * {@link MapAlgebraOperands}, compared with a transient that puts each incoming entry. The setup
 * checks the result and ends with {@code System.gc()}, so that the fixture is measured compacted.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class PersistentTrieMapPutAllBenchmark {

  // A small trie, and a large one in which the small incoming maps fall below the bound for puts
  // entry by entry.
  @Param({"16", "4096"})
  public int size;

  @Param public MapAlgebraOperands.Shape shape;

  private Map.Immutable<Object, Integer> receiver;
  private Map.Immutable<Object, Integer> incoming;

  @Setup
  public void setUp() {
    final MapAlgebraOperands operands = new MapAlgebraOperands(shape, size);
    receiver = operands.receiver;
    incoming = operands.incoming;

    final HashMap<Object, Integer> expected = new HashMap<>(receiver);
    expected.putAll(incoming);
    final Map.Immutable<Object, Integer> result = receiver.__putAll(incoming);
    if (!expected.equals(result)
        || expected.hashCode() != result.hashCode()
        || !expected.equals(transientPutAll())) {
      throw new IllegalStateException(shape + ": wrong result");
    }

    System.gc();
  }

  @Benchmark
  public Map.Immutable<Object, Integer> putAll() {
    return receiver.__putAll(incoming);
  }

  @Benchmark
  public Map.Immutable<Object, Integer> transientPutAll() {
    final Map.Transient<Object, Integer> editor = receiver.asTransient();
    editor.__putAll(incoming);
    return editor.freeze();
  }
}
