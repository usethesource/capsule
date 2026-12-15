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
import java.util.function.BinaryOperator;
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
 * {@code __mergeAll} with a resolver for the operand shapes of {@link MapAlgebraOperands},
 * compared with a transient that looks up and puts each incoming entry. The setup checks the
 * result and the number of resolver calls, and ends with {@code System.gc()}, so that the fixture
 * is measured compacted.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class PersistentTrieMapMergeAllBenchmark {

  // INCOMING returns the incoming value object, as putAll does. SUM computes a value from both.
  public enum Resolver {
    INCOMING((existing, incoming) -> incoming),
    SUM(Integer::sum);

    private final BinaryOperator<Integer> function;

    Resolver(final BinaryOperator<Integer> function) {
      this.function = function;
    }
  }

  // A small trie, and a large one in which the small incoming maps fall below the bound for puts
  // entry by entry.
  @Param({"16", "4096"})
  public int size;

  @Param public MapAlgebraOperands.Shape shape;

  @Param public Resolver resolver;

  private BinaryOperator<Integer> function;
  private Map.Immutable<Object, Integer> receiver;
  private Map.Immutable<Object, Integer> incoming;

  @Setup
  public void setUp() {
    final MapAlgebraOperands operands = new MapAlgebraOperands(shape, size);
    receiver = operands.receiver;
    incoming = operands.incoming;
    function = resolver.function;

    final HashMap<Object, Integer> expected = new HashMap<>(receiver);
    incoming.forEach((key, value) -> expected.merge(key, value, function));
    int common = 0;
    for (Object key : incoming.keySet()) {
      if (receiver.containsKey(key)) {
        common++;
      }
    }

    final int[] calls = {0};
    final Map.Immutable<Object, Integer> result =
        receiver.__mergeAll(
            incoming,
            (a, b) -> {
              calls[0]++;
              return function.apply(a, b);
            });
    if (calls[0] != common
        || !expected.equals(result)
        || expected.hashCode() != result.hashCode()
        || !expected.equals(entrywise())) {
      throw new IllegalStateException(shape + ": wrong result");
    }

    System.gc();
  }

  @Benchmark
  public Map.Immutable<Object, Integer> mergeAll() {
    return receiver.__mergeAll(incoming, function);
  }

  @Benchmark
  public Map.Immutable<Object, Integer> entrywise() {
    final Map.Transient<Object, Integer> editor = receiver.asTransient();
    for (java.util.Map.Entry<Object, Integer> entry : incoming.entrySet()) {
      final Integer existing = editor.get(entry.getKey());
      editor.__put(
          entry.getKey(),
          existing == null ? entry.getValue() : function.apply(existing, entry.getValue()));
    }
    return editor.freeze();
  }
}
