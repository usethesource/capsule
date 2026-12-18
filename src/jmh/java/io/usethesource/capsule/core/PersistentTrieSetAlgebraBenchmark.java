/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.Set;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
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
 * Benchmarks union, intersection, subtraction and {@code __retainAll} for the operand histories
 * in {@link History}. Scrambling the hash codes gives the tries an irregular shape. Setup checks
 * the results and the sharing between operands before requesting garbage collection.
 *
 * <p>At size 4096, {@code SOME_RIGHT} and {@code HALF_RIGHT} reach the thresholds for individual
 * edits in union and subtraction, respectively. At size 16, both have the same eight members
 * as {@code FEW_RIGHT}.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(2)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class PersistentTrieSetAlgebraBenchmark {

  public enum History {
    /** Both operands are the same set. */
    SELF,
    /** The right operand derives from the left one by one removal and one insertion. */
    SHARED_EDIT,
    /** The right operand has the members of {@code SHARED_EDIT}, but no node of the left one. */
    REBUILT_EDIT,
    /** The right operand has the members of the left one, but none of its nodes. */
    REBUILT_EQUAL,
    /** Each left member plus one, so that the operands occupy disjoint root slots. */
    DISJOINT,
    /** Independent operands that overlap in half of their members. */
    MIXED_HALF,
    /** Independent operands without common members whose root slots overlap. */
    MIXED_DISJOINT,
    /** A right operand of one left member and one other number. */
    TINY_RIGHT,
    /** An independent right operand of {@code min(8, size)} members, half in the left one. */
    FEW_RIGHT,
    /** An independent right operand of {@code max(8, size / 16)} members, half in the left one. */
    SOME_RIGHT,
    /** An independent right operand of {@code max(8, size / 2)} members, half in the left one. */
    HALF_RIGHT,
    /** A left operand of one member of the right one and one other number. */
    TINY_LEFT
  }

  // A small trie, and a large one in which the small right operands fall below the bounds.
  @Param({"16", "4096"})
  public int size;

  @Param public History history;

  private Set.Immutable<Integer> left;
  private Set.Immutable<Integer> right;

  @Setup
  public void setUp() {
    if (size <= 0) {
      throw new IllegalArgumentException("size must be positive");
    }

    Set.Immutable<Integer> members = PersistentTrieSet.of();
    Set.Immutable<Integer> nonMembers = PersistentTrieSet.of();
    for (int i = 0; i < size; i++) {
      members = members.__insert(member(i));
      nonMembers = nonMembers.__insert(member(i) + 1);
    }
    final int first = member(0);
    final Set.Immutable<Integer> edited = members.__remove(first).__insert(first + 1);

    left = members;
    switch (history) {
      case SELF:
        right = members;
        break;
      case SHARED_EDIT:
        right = edited;
        break;
      case REBUILT_EDIT:
        right = rebuild(edited);
        break;
      case REBUILT_EQUAL:
        right = rebuild(members);
        break;
      case DISJOINT:
        right = nonMembers;
        break;
      case MIXED_HALF:
        right = membersFrom(size / 2);
        break;
      case MIXED_DISJOINT:
        right = membersFrom(size);
        break;
      case TINY_RIGHT:
        right = PersistentTrieSet.of(first, first + 1);
        break;
      case FEW_RIGHT:
        right = sample(Math.min(8, size));
        break;
      case SOME_RIGHT:
        right = sample(Math.max(8, size / 16));
        break;
      case HALF_RIGHT:
        right = sample(Math.max(8, size / 2));
        break;
      case TINY_LEFT:
        left = PersistentTrieSet.of(first, first + 1);
        right = members;
        break;
      default:
        throw new IllegalArgumentException(history.toString());
    }

    checkSharing();
    checkResults();
    System.gc();
  }

  private static Set.Immutable<Integer> rebuild(final Set.Immutable<Integer> source) {
    Set.Immutable<Integer> copy = PersistentTrieSet.of();
    for (Integer member : source) {
      copy = copy.__insert(member);
    }
    return copy;
  }

  // The members of the left operand. Scrambling spreads their hash codes like those of hashed
  // objects, and doubling makes them even, so that member(i) + 1 is never a member and lands in a
  // root slot that no member occupies.
  private static int member(final int index) {
    return scramble(index) << 1;
  }

  // Each step of this 31-bit variant of the MurmurHash3 finalizer is invertible, so distinct
  // nonnegative indices give distinct members even after doubling.
  private static int scramble(final int value) {
    int x = value & 0x7fffffff;
    x ^= x >>> 16;
    x = x * 0x85ebca6b & 0x7fffffff;
    x ^= x >>> 13;
    x = x * 0xc2b2ae35 & 0x7fffffff;
    return x ^ (x >>> 16);
  }

  // Builds size members, from the given index on, independently of the left operand.
  private Set.Immutable<Integer> membersFrom(final int from) {
    Set.Immutable<Integer> set = PersistentTrieSet.of();
    for (int i = from; i < from + size; i++) {
      set = set.__insert(member(i));
    }
    return set;
  }

  // count / 2 members of the left operand and count / 2 numbers that it does not contain.
  private static Set.Immutable<Integer> sample(final int count) {
    Set.Immutable<Integer> set = PersistentTrieSet.of();
    for (int i = 0; i < count / 2; i++) {
      set = set.__insert(member(i)).__insert(member(i) + 1);
    }
    return set;
  }

  private void checkSharing() {
    final java.util.Set<Object> leftNodes = nodes(left);
    final int total = leftNodes.size();
    leftNodes.retainAll(nodes(right));
    final int shared = leftNodes.size();

    final boolean expected;
    switch (history) {
      case SELF:
        expected = shared == total;
        break;
      case SHARED_EDIT:
        // The edit copies the nodes on its paths and keeps all others.
        expected = shared > 0 && shared < total;
        break;
      default:
        expected = shared == 0;
    }
    if (!expected) {
      throw new IllegalStateException(history + ": " + shared + " of " + total + " shared");
    }
  }

  private void checkResults() {
    final HashSet<Integer> union = new HashSet<>(left);
    union.addAll(right);
    final HashSet<Integer> intersection = new HashSet<>(left);
    intersection.retainAll(right);
    final HashSet<Integer> difference = new HashSet<>(left);
    difference.removeAll(right);

    if (!union.equals(left.union(right))
        || !intersection.equals(left.intersect(right))
        || !intersection.equals(left.__retainAll(right))
        || !difference.equals(left.subtract(right))) {
      throw new IllegalStateException(history + ": wrong result");
    }
  }

  private static java.util.Set<Object> nodes(final Set.Immutable<Integer> set) {
    final java.util.Set<Object> identities = Collections.newSetFromMap(new IdentityHashMap<>());
    collect(((PersistentTrieSet<Integer>) set).getRootNode(), identities);
    return identities;
  }

  private static void collect(
      final PersistentTrieSet.AbstractSetNode<Integer> node,
      final java.util.Set<Object> identities) {
    if (identities.add(node)) {
      for (int i = 0; i < node.nodeArity(); i++) {
        collect(node.getNode(i), identities);
      }
    }
  }

  @Benchmark
  public Set.Immutable<Integer> union() {
    return left.union(right);
  }

  @Benchmark
  public Set.Immutable<Integer> intersect() {
    return left.intersect(right);
  }

  @Benchmark
  public Set.Immutable<Integer> subtract() {
    return left.subtract(right);
  }

  @Benchmark
  public Set.Immutable<Integer> retainAll() {
    return left.__retainAll(right);
  }
}
