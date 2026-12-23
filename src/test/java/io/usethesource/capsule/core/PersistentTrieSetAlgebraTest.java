/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode.bitpos;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Set;
import io.usethesource.capsule.generators.CollidableInteger;
import io.usethesource.capsule.generators.InstrumentedInteger;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Random;
import java.util.TreeSet;
import org.junit.Test;

public class PersistentTrieSetAlgebraTest {

  private static CollidableInteger key(final int value, final int hash) {
    return new CollidableInteger(value, hash);
  }

  @Test
  public void allPairsOfSubsetsAcrossCollisionAndPartitionBoundaries() {
    // Two members collide on hash 31. The next two differ from it only in the last partition, the
    // top two bits. Hashes 0 and 1 take other root slots.
    final int[] hashes = {31, 31, 0x8000001f, 0x4000001f, 0, 1};
    // 33 more members, three in each of root slots 2 to 12, in both operands, keep the operands
    // above the bounds for edits member by member.
    Set.Immutable<CollidableInteger> padding = PersistentTrieSet.of();
    for (int i = 0; i < 33; i++) {
      padding = padding.__insert(key(100 + i, 2 + i % 11 + 32 * (i / 11)));
    }

    for (int l = 0; l < 1 << hashes.length; l++) {
      for (int r = 0; r < 1 << hashes.length; r++) {
        Set.Immutable<CollidableInteger> left = PersistentTrieSet.of();
        Set.Immutable<CollidableInteger> right = PersistentTrieSet.of();
        for (int i = 0; i < hashes.length; i++) {
          if ((l & 1 << i) != 0) {
            left = left.__insert(key(i, hashes[i]));
          }
          if ((r & 1 << i) != 0) {
            right = right.__insert(key(i, hashes[i]));
          }
        }
        verifyAllOperations(left, right);
        verifyAllOperations(left.__insertAll(padding), right.__insertAll(padding));
      }
    }
  }

  @Test
  public void randomOperandsWithCollidingAndSpreadHashes() {
    final Random random = new Random(737);

    for (int trial = 0; trial < 240; trial++) {
      Set.Immutable<CollidableInteger> left = PersistentTrieSet.of();
      Set.Immutable<CollidableInteger> right = PersistentTrieSet.of();
      for (int value = 0; value < 96; value++) {
        // All members collide, or 16 hashes differ only in their top four bits and share a long
        // path, or 96 values share 16 hashes in root slots 0 to 15, or hashes spread. About 48
        // members per operand keep most operations above the bounds for edits member by member.
        final int hash;
        switch (trial % 4) {
          case 0:
            hash = 0x8000001f;
            break;
          case 1:
            hash = value << 28;
            break;
          case 2:
            hash = random.nextInt(16);
            break;
          default:
            hash = random.nextInt();
        }
        if (random.nextBoolean()) {
          left = left.__insert(key(value, hash));
        }
        if (random.nextBoolean()) {
          right = right.__insert(key(value, hash));
        }
      }

      verifyAllOperations(left, right);
      if (!left.isEmpty()) {
        // An edited copy shares all paths with left except those of the two edits.
        final Set.Immutable<CollidableInteger> edited =
            left.__remove(left.iterator().next()).__insert(key(100, 31));
        verifyAllOperations(left, edited);
      }
    }
  }

  @Test
  public void operandsOfDifferentSizesSharingACollisionNode() {
    // Of the hashes 2 to 64, only 32 and 64 share root slot 0 with the colliding pair, so the large
    // operand copies the first two nodes of their path and shares the nodes below.
    final Set.Immutable<CollidableInteger> small = PersistentTrieSet.of(key(0, 0), key(1, 0));
    Set.Immutable<CollidableInteger> large = small;
    for (int value = 2; value <= 64; value++) {
      large = large.__insert(key(value, value));
    }

    verifyAllOperations(large, small);
    verifyAllOperations(small, large);
    // A third colliding member gives small a collision node that large does not share.
    verifyAllOperations(large, small.__insert(key(100, 0)));
    verifyAllOperations(large, PersistentTrieSet.of());
    verifyAllOperations(PersistentTrieSet.of(), large);
  }

  @Test
  public void sharedCollisionNodeIsNotVisited() {
    final InstrumentedInteger first = new InstrumentedInteger(1, 31);
    final InstrumentedInteger second = new InstrumentedInteger(2, 31);
    final InstrumentedInteger removed = new InstrumentedInteger(3, 0);
    final InstrumentedInteger inserted = new InstrumentedInteger(4, 32);

    // first and second collide below root slot 31. The edit replaces the member in root slot 0, so
    // both operands share the collision node. 30 more members in root slots 1 to 30 keep both
    // operands above the bounds for edits member by member, so that each operation traverses the
    // tries.
    Set.Immutable<InstrumentedInteger> left = PersistentTrieSet.of(first, second, removed);
    for (int i = 1; i <= 30; i++) {
      left = left.__insert(new InstrumentedInteger(10 + i, i));
    }
    final Set.Immutable<InstrumentedInteger> right = left.__remove(removed).__insert(inserted);
    assertSame(rootOf(left).getNode(0), rootOf(right).getNode(0));

    first.failHashCode(true);
    second.failHashCode(true);
    first.resetCalls();
    second.resetCalls();

    assertEquals(34, left.union(right).size());
    assertEquals(32, left.intersect(right).size());
    assertSame(removed, left.subtract(right).get(removed));
    assertEquals(0, first.equalsCalls() + second.equalsCalls());
  }

  @Test
  public void unionKeepsOneSidedBranchesOfBothOperands() {
    // 1 and 33 share root slot 1, and 2 and 34 share root slot 2, so that each operand holds a
    // child that the other one lacks.
    final Set.Immutable<Integer> left = PersistentTrieSet.of(1, 33);
    final Set.Immutable<Integer> right = PersistentTrieSet.of(2, 34);

    for (Set.Immutable<Integer> union : Arrays.asList(left.union(right), left.__insertAll(right))) {
      assertSame(rootOf(left).getNode(0), rootOf(union).getNode(0));
      assertSame(rootOf(right).getNode(0), rootOf(union).getNode(1));
    }
  }

  @Test
  public void unchangedChildInACommonSlotIsKept() {
    // 1, 33 and 65 form the child in root slot 1, where the right operand holds 33 inline. 17
    // more members, in root slots 15 to 31, keep the right operand above the bound for inserts
    // member by member. The left operand is the larger one, so that it supplies the common members.
    Set.Immutable<Integer> left = PersistentTrieSet.of(1, 33, 65);
    for (int member = 2; member <= 20; member++) {
      left = left.__insert(member);
    }
    Set.Immutable<Integer> right = PersistentTrieSet.of(33);
    for (int member = 15; member <= 31; member++) {
      right = right.__insert(member);
    }

    final Set.Immutable<Integer> union = left.union(right);

    final HashSet<Integer> expected = new HashSet<>(left);
    expected.addAll(right);
    assertEqualToReference(expected, union);
    assertSame(rootOf(left).nodeAt(bitpos(1)), rootOf(union).nodeAt(bitpos(1)));
  }

  @Test
  public void smallerReceiverKeepsTheNodesOfAnArgumentThatHoldsItsMembers() {
    Set.Immutable<Integer> large = PersistentTrieSet.of();
    for (int i = 0; i < 4096; i++) {
      large = large.__insert(i);
    }
    // Take the Integer objects from large because node reuse compares members by identity.
    Set.Immutable<Integer> half = PersistentTrieSet.of();
    int index = 0;
    for (Integer member : large) {
      if (index++ % 2 == 0) {
        half = half.__insert(member);
      }
    }

    assertSame(large, half.__insertAll(large));
    assertSame(large, half.union(large));

    final Set.Immutable<Integer> extended = half.__insert(-1).__insertAll(large);
    final HashSet<Integer> expected = new HashSet<>(large);
    expected.add(-1);
    assertEqualToReference(expected, extended);
    // Only the path to -1 differs from large, so the result adds at most one node per level.
    assertTrue(newNodes(extended, large) <= depthOf(extended));
  }

  @Test
  public void resultsThatEqualAnOperandAreThatOperand() {
    // "Aa" and "BB" have the same hash code.
    final Set.Immutable<String> members = PersistentTrieSet.of("Aa", "BB", "z");
    final Set.Immutable<String> rebuilt = PersistentTrieSet.of("BB", "z", "Aa");
    final Set.Immutable<String> subset = PersistentTrieSet.of("Aa", "BB");
    final Set.Immutable<String> other = PersistentTrieSet.of("x", "y");

    assertSame(members, Set.Immutable.<String>of().__insertAll(members));
    assertSame(members, members.__insertAll(rebuilt));
    assertSame(members, members.__insertAll(subset));
    assertSame(members, members.union(subset));
    assertSame(members, subset.union(members));
    assertSame(subset, members.intersect(subset));
    assertSame(subset, subset.intersect(members));
    assertSame(members, members.__retainAll(rebuilt));
    assertSame(members, members.subtract(other));
    assertSame(members, members.__removeAll(other));
    assertSame(members, members.intersect(members));
    assertTrue(members.subtract(members).isEmpty());
    // 1 and 33 share root slot 1, so this intersection empties a copy of the receiver instead of
    // taking the shortcut for disjoint roots.
    assertSame(PersistentTrieSet.of(), PersistentTrieSet.of(1).intersect(PersistentTrieSet.of(33)));

    // 17 members in root slots 0 to 16, without a child, and an extension by one member. Both
    // exceed the bound for inserts member by member, so that the unions traverse the roots.
    Set.Immutable<Integer> flat = PersistentTrieSet.of();
    for (int member = 0; member <= 16; member++) {
      flat = flat.__insert(member);
    }
    final Set.Immutable<Integer> extended = flat.__insert(17);
    assertSame(extended, flat.__insertAll(extended));
    assertSame(extended, flat.union(extended));

    // Removing the last member leaves an empty set that is not PersistentTrieSet.of().
    final Set.Immutable<String> emptied = PersistentTrieSet.of("x").__remove("x");
    assertSame(emptied, emptied.__insertAll(PersistentTrieSet.of()));
    assertSame(emptied, emptied.__removeAll(PersistentTrieSet.of()));
    assertSame(emptied, emptied.__retainAll(PersistentTrieSet.of()));
  }

  @Test
  public void collisionNodeWithTheMembersOfTheOtherOperandIsItsNode() {
    // 1, 2 and 3 collide on hash 0. 31 more members in root slots 1 to 31 keep the operands
    // above the bounds for edits member by member.
    Set.Immutable<CollidableInteger> fewer = PersistentTrieSet.of(key(1, 0), key(2, 0));
    for (int slot = 1; slot <= 31; slot++) {
      fewer = fewer.__insert(key(100 + slot, slot));
    }
    final Set.Immutable<CollidableInteger> more = fewer.__insert(key(3, 0));

    assertSame(more, fewer.__insertAll(more));
    assertSame(fewer, more.__retainAll(fewer));
  }

  @Test
  public void bulkOperationsWithForeignSetsKeepTheReceiverWhenNothingChanges() {
    final Set.Immutable<Integer> set = PersistentTrieSet.of(1, 2, 3);

    assertSame(set, set.__insertAll(new HashSet<>(Arrays.asList(1, 2))));
    assertSame(set, set.__removeAll(new HashSet<>(Arrays.asList(4, 5))));
    assertSame(set, set.__retainAll(new HashSet<>(Arrays.asList(1, 2, 3, 4))));
    assertSame(set, set.subtract(AbstractSpecialisedImmutableSet.setOf(4)));

    assertEquals(PersistentTrieSet.of(3), set.__removeAll(new HashSet<>(Arrays.asList(1, 2))));
    assertEquals(PersistentTrieSet.of(1), set.__retainAll(new HashSet<>(Arrays.asList(1, 4))));
  }

  @Test
  public void retainAllAsksTheArgumentForMembership() {
    final java.util.Set<String> caseInsensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    caseInsensitive.add("a");

    final Set.Immutable<String> set = PersistentTrieSet.of("A", "B");

    assertEquals(PersistentTrieSet.of("A"), set.__retainAll(caseInsensitive));
    assertEquals(2, set.size());
  }

  @Test
  public void operandsOfOtherImplementationsAndNullArguments() {
    final Set.Immutable<Integer> trie = PersistentTrieSet.of(1, 33);
    final Set.Immutable<Integer> singleton = AbstractSpecialisedImmutableSet.setOf(1);

    // The specialised sets inherit the defaults, which call the static operations, so these must
    // not call the instance methods back.
    assertEquals(trie, trie.union(singleton));
    assertEquals(trie, singleton.union(trie));
    assertEquals(singleton, trie.intersect(singleton));
    assertEquals(singleton, Set.Immutable.intersect(singleton, trie));
    assertEquals(PersistentTrieSet.of(33), trie.subtract(singleton));
    assertTrue(Set.Immutable.subtract(singleton, trie).isEmpty());

    assertSame(trie, trie.union(null));
    assertSame(trie, Set.Immutable.union(null, trie));
    assertSame(trie, Set.Immutable.union(trie, null));
    assertSame(trie, trie.subtract(null));
    assertTrue(trie.intersect(null).isEmpty());
    assertTrue(Set.Immutable.intersect(null, trie).isEmpty());
    assertTrue(Set.Immutable.subtract(null, trie).isEmpty());
    assertTrue(Set.Immutable.<Integer>union(null, null).isEmpty());
  }

  private static void verifyAllOperations(
      final Set.Immutable<CollidableInteger> left, final Set.Immutable<CollidableInteger> right) {
    final HashSet<CollidableInteger> leftBefore = new HashSet<>(left);
    final HashSet<CollidableInteger> rightBefore = new HashSet<>(right);

    final HashSet<CollidableInteger> union = new HashSet<>(left);
    union.addAll(right);
    final HashSet<CollidableInteger> intersection = new HashSet<>(left);
    intersection.retainAll(right);
    final HashSet<CollidableInteger> difference = new HashSet<>(left);
    difference.removeAll(right);

    final Set.Immutable<CollidableInteger> unionResult = left.union(right);
    final Set.Immutable<CollidableInteger> intersectionResult = left.intersect(right);
    final Set.Immutable<CollidableInteger> inserted = left.__insertAll(right);
    final Set.Immutable<CollidableInteger> retained = left.__retainAll(right);

    assertEqualToReference(union, unionResult);
    assertEqualToReference(union, Set.Immutable.union(left, right));
    assertEqualToReference(union, inserted);
    assertEqualToReference(intersection, intersectionResult);
    assertEqualToReference(intersection, Set.Immutable.intersect(left, right));
    assertEqualToReference(intersection, retained);
    assertEqualToReference(difference, left.subtract(right));
    assertEqualToReference(difference, Set.Immutable.subtract(left, right));
    assertEqualToReference(difference, left.__removeAll(right));

    final Set.Immutable<CollidableInteger> larger = left.size() > right.size() ? left : right;
    final Set.Immutable<CollidableInteger> smaller = left.size() <= right.size() ? left : right;
    for (CollidableInteger member : intersection) {
      assertSame(larger.get(member), unionResult.get(member));
      assertSame(smaller.get(member), intersectionResult.get(member));
      assertSame(left.get(member), retained.get(member));
    }
    for (CollidableInteger member : left) {
      assertSame(member, inserted.get(member));
    }

    assertEqualToReference(leftBefore, left);
    assertEqualToReference(rightBefore, right);
  }

  private static <K> void assertEqualToReference(
      final java.util.Set<K> expected, final Set.Immutable<K> actual) {
    Set.Immutable<K> reference = PersistentTrieSet.of();
    for (K member : expected) {
      reference = reference.__insert(member);
    }

    assertEquals(expected.size(), actual.size());
    assertEquals(expected.hashCode(), actual.hashCode());
    assertEquals(expected, new HashSet<>(actual));
    assertEquals(reference, actual);
    assertEquals(actual, reference);
    for (K member : expected) {
      assertTrue(actual.contains(member));
    }
  }

  // Counts the nodes of the result that the operand does not hold.
  private static <K> int newNodes(final Set.Immutable<K> result, final Set.Immutable<K> operand) {
    final java.util.Set<Object> nodes = nodesOf(result);
    nodes.removeAll(nodesOf(operand));
    return nodes.size();
  }

  private static <K> java.util.Set<Object> nodesOf(final Set.Immutable<K> set) {
    final java.util.Set<Object> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
    final Deque<PersistentTrieSet.CompactSetNode<K>> pending = new ArrayDeque<>();
    pending.push(rootOf(set));
    while (!pending.isEmpty()) {
      final PersistentTrieSet.CompactSetNode<K> node = pending.pop();
      if (nodes.add(node)) {
        for (int i = 0; i < node.nodeArity(); i++) {
          pending.push(node.getNode(i));
        }
      }
    }
    return nodes;
  }

  private static <K> int depthOf(final Set.Immutable<K> set) {
    return depthOf(rootOf(set));
  }

  private static <K> int depthOf(final PersistentTrieSet.CompactSetNode<K> node) {
    int depth = 0;
    for (int i = 0; i < node.nodeArity(); i++) {
      depth = Math.max(depth, depthOf(node.getNode(i)));
    }
    return depth + 1;
  }

  @SuppressWarnings("unchecked")
  private static <K> PersistentTrieSet.CompactSetNode<K> rootOf(final Set.Immutable<K> set) {
    return (PersistentTrieSet.CompactSetNode<K>) ((PersistentTrieSet<K>) set).getRootNode();
  }

  private static InstrumentedInteger[] members(final int count) {
    final InstrumentedInteger[] members = new InstrumentedInteger[count];
    for (int i = 0; i < count; i++) {
      members[i] = new InstrumentedInteger(i, i);
    }
    return members;
  }

  // For n >= 32, each member has a root slot that members(n) also uses. For n <= 640 and
  // count <= 383, no slot below the root holds members of both arrays.
  private static InstrumentedInteger[] own(final int count) {
    final InstrumentedInteger[] members = new InstrumentedInteger[count];
    for (int i = 0; i < count; i++) {
      members[i] = new InstrumentedInteger(1000 + i, 1 + i + 32 * 20);
    }
    return members;
  }

  private static Set.Immutable<InstrumentedInteger> setOf(
      final InstrumentedInteger[] members, final int from, final int to) {
    Set.Immutable<InstrumentedInteger> set = PersistentTrieSet.of();
    for (int i = from; i < to; i++) {
      set = set.__insert(members[i]);
    }
    return set;
  }

  private static int hashCodeCalls(
      final InstrumentedInteger[] members, final int from, final int to) {
    int calls = 0;
    for (int i = from; i < to; i++) {
      calls += members[i].hashCodeCalls();
    }
    return calls;
  }

  private static void resetCalls(final InstrumentedInteger[]... groups) {
    for (InstrumentedInteger[] group : groups) {
      for (InstrumentedInteger member : group) {
        member.resetCalls();
      }
    }
  }

  @Test
  public void insertingALargerSetHashesNoMemberThatOnlyItHolds() {
    final InstrumentedInteger[] large = members(200);
    final InstrumentedInteger[] own = own(5);
    final Set.Immutable<InstrumentedInteger> other = setOf(large, 0, 200);
    final Set.Immutable<InstrumentedInteger> small =
        setOf(large, 0, 15).__insertAll(setOf(own, 0, 5));
    final HashSet<InstrumentedInteger> expected = new HashSet<>(other);
    expected.addAll(small);
    resetCalls(large, own);

    final Set.Immutable<InstrumentedInteger> result = small.__insertAll(other);

    assertEquals("members that only the larger set holds", 0, hashCodeCalls(large, 15, 200));
    assertEqualToReference(expected, result);
  }

  @Test
  public void retainingASmallerSetHashesNoMemberThatOnlyTheReceiverHolds() {
    final InstrumentedInteger[] large = members(200);
    final InstrumentedInteger[] own = own(5);
    final Set.Immutable<InstrumentedInteger> receiver = setOf(large, 0, 200);
    final Set.Immutable<InstrumentedInteger> small =
        setOf(large, 0, 15).__insertAll(setOf(own, 0, 5));
    final HashSet<InstrumentedInteger> expected = new HashSet<>(receiver);
    expected.retainAll(small);
    resetCalls(large, own);

    final Set.Immutable<InstrumentedInteger> result = receiver.__retainAll(small);

    assertEquals("members that only the receiver holds", 0, hashCodeCalls(large, 15, 200));
    assertEqualToReference(expected, result);
  }

  @Test
  public void subtractingASlightlySmallerSetHashesNoSurvivor() {
    // The removed set is smaller than the receiver but holds more than half as many members. So
    // the subtraction traverses the tries and does not count the survivors.
    final InstrumentedInteger[] large = members(200);
    final InstrumentedInteger[] own = own(5);
    final Set.Immutable<InstrumentedInteger> receiver = setOf(large, 0, 200);
    final Set.Immutable<InstrumentedInteger> removed =
        setOf(large, 0, 150).__insertAll(setOf(own, 0, 5));
    final HashSet<InstrumentedInteger> expected = new HashSet<>(receiver);
    expected.removeAll(removed);
    resetCalls(large, own);

    final Set.Immutable<InstrumentedInteger> result = receiver.subtract(removed);

    assertEquals("the members that survive", 0, hashCodeCalls(large, 150, 200));
    assertEqualToReference(expected, result);
  }

  @Test
  public void subtractingASmallerSetWithoutCommonMembersReturnsTheReceiver() {
    // The removed set is smaller than the receiver but holds more than half as many members. So
    // the subtraction traverses the tries and counts the members that only the removed set holds.
    final Set.Immutable<InstrumentedInteger> receiver = setOf(members(64), 0, 64);
    final Set.Immutable<InstrumentedInteger> removed = setOf(own(48), 0, 48);

    assertSame(receiver, receiver.subtract(removed));
    assertSame(receiver, receiver.__removeAll(removed));
  }

  @Test
  public void insertingASmallerSetHashesNoMemberThatOnlyTheReceiverHolds() {
    final InstrumentedInteger[] large = members(400);
    final InstrumentedInteger[] own = own(5);
    final Set.Immutable<InstrumentedInteger> receiver = setOf(large, 0, 400);
    final Set.Immutable<InstrumentedInteger> small =
        setOf(large, 0, 100).__insertAll(setOf(own, 0, 5));
    // The traversal finds each common member in a child of both sets and does not hash it.
    assertEquals("root slots of small that hold a member inline", 0, rootOf(small).dataMap());
    final HashSet<InstrumentedInteger> expected = new HashSet<>(receiver);
    expected.addAll(small);
    resetCalls(large, own);

    final Set.Immutable<InstrumentedInteger> result = receiver.__insertAll(small);

    assertEquals("members that both sets hold", 0, hashCodeCalls(large, 0, 100));
    assertEquals("members that only the receiver holds", 0, hashCodeCalls(large, 100, 400));
    assertEqualToReference(expected, result);
  }

  @Test
  public void retainingALargerSetHashesNoMemberThatOnlyItHolds() {
    final InstrumentedInteger[] large = members(400);
    final InstrumentedInteger[] own = own(5);
    final Set.Immutable<InstrumentedInteger> other = setOf(large, 0, 400);
    final Set.Immutable<InstrumentedInteger> small =
        setOf(large, 0, 100).__insertAll(setOf(own, 0, 5));
    final HashSet<InstrumentedInteger> expected = new HashSet<>(small);
    expected.retainAll(other);
    resetCalls(large, own);

    final Set.Immutable<InstrumentedInteger> result = small.__retainAll(other);

    assertEquals("members that both sets hold", 0, hashCodeCalls(large, 0, 100));
    assertEquals("members that only the larger set holds", 0, hashCodeCalls(large, 100, 400));
    assertEqualToReference(expected, result);
  }

  @Test
  public void subtractingALargerSetHashesNoMemberThatOnlyItHolds() {
    final InstrumentedInteger[] large = members(400);
    final InstrumentedInteger[] own = own(5);
    final Set.Immutable<InstrumentedInteger> removed = setOf(large, 0, 400);
    final Set.Immutable<InstrumentedInteger> small =
        setOf(large, 0, 100).__insertAll(setOf(own, 0, 5));
    final HashSet<InstrumentedInteger> expected = new HashSet<>(small);
    expected.removeAll(removed);
    resetCalls(large, own);

    final Set.Immutable<InstrumentedInteger> result = small.subtract(removed);

    assertEquals("members that both sets hold", 0, hashCodeCalls(large, 0, 100));
    assertEquals("members that only the larger set holds", 0, hashCodeCalls(large, 100, 400));
    assertEqualToReference(expected, result);
  }

  @Test
  public void aUnionHashesEachMemberOfASplitSlotOnce() {
    final InstrumentedInteger[] large = members(200);
    // The hash codes i and i + 1024 agree in the root slot and in the child slot, so each member
    // of colliding meets a member of large in a child slot that the union splits.
    final InstrumentedInteger[] colliding = new InstrumentedInteger[100];
    for (int i = 0; i < colliding.length; i++) {
      colliding[i] = new InstrumentedInteger(2000 + i, i + 1024);
    }
    final Set.Immutable<InstrumentedInteger> larger = setOf(large, 0, 200);
    final Set.Immutable<InstrumentedInteger> smaller = setOf(colliding, 0, 100);
    final HashSet<InstrumentedInteger> expected = new HashSet<>(larger);
    expected.addAll(smaller);

    resetCalls(large, colliding);
    final Set.Immutable<InstrumentedInteger> intoLarger = larger.__insertAll(smaller);
    assertEquals("inserted members", 100, hashCodeCalls(colliding, 0, 100));
    assertEquals("members of the receiver", 100, hashCodeCalls(large, 0, 100));

    resetCalls(large, colliding);
    final Set.Immutable<InstrumentedInteger> intoSmaller = smaller.__insertAll(larger);
    assertEquals("members of the receiver", 100, hashCodeCalls(colliding, 0, 100));
    assertEquals("inserted members", 100, hashCodeCalls(large, 0, 100));
    assertEquals("members that only the inserted set holds", 0, hashCodeCalls(large, 100, 200));

    assertEqualToReference(expected, intoLarger);
    assertEqualToReference(expected, intoSmaller);
  }
}
