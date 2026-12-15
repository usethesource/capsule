/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode.BIT_PARTITION_SIZE;
import static io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode.HASH_CODE_LENGTH;
import static io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode.bitpos;
import static io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode.mask;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Set;
import io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class PersistentTrieSetAlgebraHistoryTest {

  @Test
  public void retainedVersionsSurviveEditsOfDescendants() {
    final Random random = new Random(743313);
    final List<Set.Immutable<Integer>> versions = new ArrayList<>();
    final List<HashSet<Integer>> models = new ArrayList<>();
    versions.add(PersistentTrieSet.of());
    models.add(new HashSet<>());

    for (int step = 0; step < 400; step++) {
      final int a = random.nextInt(versions.size());
      final int b = random.nextInt(versions.size());
      final Set.Immutable<Integer> left = versions.get(a);
      final Set.Immutable<Integer> right = versions.get(b);
      final HashSet<Integer> expected = new HashSet<>(models.get(a));

      final Set.Immutable<Integer> combined;
      switch (step % 3) {
        case 0:
          combined = left.union(right);
          expected.addAll(models.get(b));
          break;
        case 1:
          combined = left.intersect(right);
          expected.retainAll(models.get(b));
          break;
        default:
          combined = left.subtract(right);
          expected.removeAll(models.get(b));
      }
      assertMatches(expected, combined);

      final Set.Transient<Integer> first = combined.asTransient();
      final Set.Transient<Integer> second = combined.asTransient();
      final HashSet<Integer> firstModel = new HashSet<>(expected);
      final HashSet<Integer> secondModel = new HashSet<>(expected);
      // The keys are multiples of 1024, some plus 31, so they fall below root slots 0 and 31. Their
      // complements fall below the same two root slots, so both transients edit the root and its
      // children in those slots.
      for (int i = 0; i < 12; i++) {
        final int key = random.nextInt(100) * 1024 + (i % 3 == 0 ? 31 : 0);
        first.__insert(key);
        firstModel.add(key);
        second.__remove(key);
        secondModel.remove(key);
        second.__insert(~key);
        secondModel.add(~key);
      }

      final Set.Immutable<Integer> successor = first.freeze();
      assertMatches(secondModel, second.freeze());
      assertMatches(expected, combined);
      assertMatches(firstModel, successor);

      versions.add(successor);
      models.add(firstModel);
      // Ten retained versions keep ancestors several steps old alive and bound the checks per step.
      if (versions.size() > 10) {
        versions.remove(0);
        models.remove(0);
      }
      for (int i = 0; i < versions.size(); i++) {
        assertMatches(models.get(i), versions.get(i));
      }
    }
  }

  private static void assertMatches(
      final java.util.Set<Integer> expected, final Set.Immutable<Integer> actual) {
    assertEquals(expected.size(), actual.size());
    assertEquals(expected.hashCode(), actual.hashCode());
    assertEquals(expected, new HashSet<>(actual));
    for (Integer member : expected) {
      assertTrue(actual.contains(member));
    }
    assertCanonical(rootOf(actual), 0, true);
  }

  /*
   * Checks the invariants on which structural equality relies. Each member occupies the slot of
   * its hash prefix, and every subtree below the root holds at least two members.
   */
  private static void assertCanonical(
      final CompactSetNode<Integer> node, final int shift, final boolean root) {
    assertTrue(node.nodeInvariant());
    if (!root) {
      assertTrue(node.size() >= 2);
    }

    if (shift >= HASH_CODE_LENGTH) {
      assertEquals(0, node.nodeArity());
      for (int i = 1; i < node.payloadArity(); i++) {
        assertEquals(node.getKey(0).hashCode(), node.getKey(i).hashCode());
      }
      return;
    }

    assertEquals(0, node.nodeMap() & node.dataMap());
    assertEquals(Integer.bitCount(node.dataMap()), node.payloadArity());
    assertEquals(Integer.bitCount(node.nodeMap()), node.nodeArity());
    for (int i = 0; i < node.payloadArity(); i++) {
      final int bit = bitpos(mask(node.getKey(i).hashCode(), shift));
      assertTrue((node.dataMap() & bit) != 0);
      assertEquals(i, node.dataIndex(bit));
    }
    for (int bits = node.nodeMap(); bits != 0; bits &= bits - 1) {
      final int bit = Integer.lowestOneBit(bits);
      final CompactSetNode<Integer> child = node.nodeAt(bit);
      for (Integer member : child) {
        assertEquals(bit, bitpos(mask(member.hashCode(), shift)));
      }
      assertCanonical(child, shift + BIT_PARTITION_SIZE, false);
    }
  }

  @SuppressWarnings("unchecked")
  private static CompactSetNode<Integer> rootOf(final Set.Immutable<Integer> set) {
    return (CompactSetNode<Integer>) ((PersistentTrieSet<Integer>) set).getRootNode();
  }
}
