/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVectorConcatLayout;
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

/**
 * Measures one concatenation. Each dense control has the same operand lengths as its partner. The
 * SHORT cases copy a singleton into a buffer. In the OVERFLOW cases, the singleton does not fit in
 * the full facing buffer, so that buffer joins the tree as a leaf. The SMALL_TREE cases join trees
 * of different heights. Each nested operand has the same height and buffers as its dense control,
 * but two half-full leaves instead of one full leaf.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
public class JmhVectorConcatBenchmarks {
  public enum Shape {
    DENSE_EQUAL,
    CHUNKED_EQUAL,
    DENSE_SHORT_LEFT,
    NESTED_SHORT_LEFT,
    DENSE_SHORT_RIGHT,
    NESTED_SHORT_RIGHT,
    DENSE_OVERFLOW_LEFT,
    NESTED_OVERFLOW_LEFT,
    DENSE_OVERFLOW_RIGHT,
    NESTED_OVERFLOW_RIGHT,
    DENSE_SMALL_TREE_LEFT,
    NESTED_SMALL_TREE_LEFT,
    DENSE_SMALL_TREE_RIGHT,
    NESTED_SMALL_TREE_RIGHT
  }

  @Param public Shape shape;

  private Vector.Immutable<Integer> left;
  private Vector.Immutable<Integer> right;

  @Setup
  public void setUp(HeapLayoutState heapLayout) {
    switch (shape) {
      case DENSE_EQUAL:
        left = range(0, 2048);
        right = range(2048, 2048);
        break;
      case CHUNKED_EQUAL:
        left = chunked(0, 2048);
        right = chunked(2048, 2048);
        break;
      case DENSE_SHORT_LEFT:
      case NESTED_SHORT_LEFT:
        left = Vector.Immutable.of(0);
        right = largeOperand(1, 1059, shape == Shape.NESTED_SHORT_LEFT);
        break;
      case DENSE_SHORT_RIGHT:
      case NESTED_SHORT_RIGHT:
        left = largeOperand(0, 1059, shape == Shape.NESTED_SHORT_RIGHT);
        right = Vector.Immutable.of(1059);
        break;
      case DENSE_OVERFLOW_LEFT:
      case NESTED_OVERFLOW_LEFT:
        left = Vector.Immutable.of(0);
        right =
            range(1, 32).concatenate(largeOperand(33, 1059, shape == Shape.NESTED_OVERFLOW_LEFT));
        PersistentRelaxedVectorConcatLayout.checkOverflow(
            left, right, 1091, shape == Shape.NESTED_OVERFLOW_LEFT, true);
        break;
      case DENSE_OVERFLOW_RIGHT:
      case NESTED_OVERFLOW_RIGHT:
        left =
            largeOperand(0, 1059, shape == Shape.NESTED_OVERFLOW_RIGHT)
                .concatenate(range(1059, 29));
        right = Vector.Immutable.of(1088);
        PersistentRelaxedVectorConcatLayout.checkOverflow(
            right, left, 1088, shape == Shape.NESTED_OVERFLOW_RIGHT, false);
        break;
      case DENSE_SMALL_TREE_LEFT:
      case NESTED_SMALL_TREE_LEFT:
        left = range(0, 65);
        right = largeOperand(65, 1123, shape == Shape.NESTED_SMALL_TREE_LEFT);
        break;
      case DENSE_SMALL_TREE_RIGHT:
      case NESTED_SMALL_TREE_RIGHT:
        left = largeOperand(0, 1123, shape == Shape.NESTED_SMALL_TREE_RIGHT);
        right = range(1123, 65);
        break;
      default:
        throw new AssertionError(shape);
    }
    heapLayout.finishSetup();
  }

  private static Vector.Immutable<Integer> largeOperand(int start, int count, boolean nested) {
    // Both joins turn a 16-element tail into an interior leaf. The last range keeps its tail.
    final int partSize = 10 * 32 + 16;
    final Vector.Immutable<Integer> operand =
        nested
            ? range(start, partSize)
                .concatenate(
                    range(start + partSize, partSize)
                        .concatenate(range(start + 2 * partSize, count - 2 * partSize)))
            : range(start, count);
    PersistentRelaxedVectorConcatLayout.check(operand, count, nested);
    return operand;
  }

  private static Vector.Immutable<Integer> chunked(int start, int count) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int offset = 0; offset < count; offset += 34) {
      vector = vector.concatenate(range(start + offset, Math.min(34, count - offset)));
    }
    return vector;
  }

  private static Vector.Immutable<Integer> range(int start, int count) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < count; i++) {
      vector = vector.pushBack(start + i);
    }
    return vector;
  }

  @Benchmark
  public Vector.Immutable<Integer> concatenate() {
    return left.concatenate(right);
  }
}
