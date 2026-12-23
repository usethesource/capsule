/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.StableHashCode;
import io.usethesource.capsule.generators.CollidableInteger;
import io.usethesource.capsule.generators.InstrumentedInteger;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Random;
import org.junit.Test;

public class PersistentTrieMapOverlayTest {

  private static CollidableInteger key(final int value, final int hash) {
    return new CollidableInteger(value, hash);
  }

  @Test
  public void randomOperandsWithCollidingAndSpreadHashes() {
    final Random random = new Random(737);

    for (int trial = 0; trial < 140; trial++) {
      Map.Immutable<CollidableInteger, String> left = PersistentTrieMap.of();
      Map.Immutable<CollidableInteger, String> right = PersistentTrieMap.of();
      for (int value = 0; value < 48; value++) {
        // All keys collide, or 48 keys share 16 hashes that differ only in their top four bits,
        // or hashes spread.
        final int hash;
        switch (trial % 3) {
          case 0:
            hash = 31;
            break;
          case 1:
            hash = value << 28;
            break;
          default:
            hash = random.nextInt();
        }
        if (random.nextBoolean()) {
          left = left.__put(key(value, hash), new String("v" + value));
        }
        if (random.nextBoolean()) {
          right =
              right.__put(key(value, hash), new String((random.nextBoolean() ? "v" : "w") + value));
        }
      }

      verifyPutAll(left, right);
      verifyPutAll(right, left);
      // Hash 31 joins the collision node of the first case.
      verifyPutAll(left, left.__put(key(100, 31), "new"));
    }
  }

  @Test
  public void incomingValueObjectReplacesAnEqualValueInEveryCollisionOrder() {
    final CollidableInteger stored = key(1, 42);
    final CollidableInteger equalKey = key(1, 42);
    final CollidableInteger other = key(2, 42);
    final String original = new String("value");
    final String replacement = new String("value");

    final Map.Immutable<CollidableInteger, String> left = PersistentTrieMap.of(stored, original);
    final Map.Immutable<CollidableInteger, String> first =
        PersistentTrieMap.of(equalKey, replacement, other, "two");
    final Map.Immutable<CollidableInteger, String> last =
        PersistentTrieMap.of(other, "two", equalKey, replacement);

    verifyPutAll(left, first);
    verifyPutAll(left, last);
    assertSame(replacement, left.__putAll(first).get(stored));
    assertSame(replacement, left.__putAll(last).get(stored));

    final Map.Immutable<CollidableInteger, String> bucket = left.__put(other, "two");
    verifyPutAll(bucket, first);
    verifyPutAll(bucket, last);
    assertSame(replacement, bucket.__putAll(first).get(stored));
    assertSame(replacement, bucket.__putAll(last).get(stored));
    assertSame(
        replacement, bucket.__putAll(PersistentTrieMap.of(equalKey, replacement)).get(stored));
    assertSame(original, bucket.get(stored));
  }

  @Test
  public void receiverIsReturnedIfEveryIncomingMappingIsAlreadyPresent() {
    // "Aa" and "BB" have the same hash code, so the receiver holds a collision node.
    final String value = new String("value");
    final Map.Immutable<String, String> left =
        PersistentTrieMap.of("Aa", value, "BB", "b", "c", "d", "x", "y");
    final Map.Immutable<String, String> subset =
        PersistentTrieMap.of("BB", "b", new String("Aa"), value, "x", "y");

    assertSame(left, left.__putAll(subset));
    assertSame(left, left.__putAll(subset.__put("c", "d")));
    assertSame(left, left.__putAll(left));
    assertSame(left, left.__putAll(PersistentTrieMap.of()));

    final String replacement = new String("value");
    final Map.Immutable<String, String> replaced = left.__putAll(subset.__put("Aa", replacement));
    assertNotSame(left, replaced);
    assertSame(replacement, replaced.get("Aa"));
  }

  @Test
  public void incomingMapIsReturnedIfItHoldsTheResult() {
    // 0 and 32 share root slot 0, and 1 and 33 share root slot 1.
    final Map.Immutable<Integer, String> base =
        PersistentTrieMap.of(0, "a", 32, "b", 1, "c", 33, "d");
    final Map.Immutable<Integer, String> edited = base.__put(0, "updated");

    assertSame(edited, base.__putAll(edited));
    assertSame(base, PersistentTrieMap.<Integer, String>of().__putAll(base));
  }

  @Test
  public void collisionNodeWithTheEntriesOfTheIncomingMapIsItsNode() {
    // 1, 2 and 3 collide on hash 0.
    final Map.Immutable<CollidableInteger, String> fewer =
        PersistentTrieMap.of(key(1, 0), "a", key(2, 0), "b");
    final Map.Immutable<CollidableInteger, String> more = fewer.__put(key(3, 0), "c");

    assertSame(more, fewer.__putAll(more));
  }

  @Test
  public void replacingAValueReusesTheIncomingCollisionNodeInEitherOrder() {
    final CollidableInteger first = key(1, 0);
    final CollidableInteger second = key(2, 0);
    final CollidableInteger third = key(3, 0);
    final Map.Immutable<CollidableInteger, String> receiver =
        PersistentTrieMap.of(first, "a", second, "b", third, "c");
    final String replacement = new String("c");
    final Map.Immutable<CollidableInteger, String> edited = receiver.__put(third, replacement);
    final Map.Immutable<CollidableInteger, String> reversed =
        PersistentTrieMap.of(third, replacement, second, "b", first, "a");

    assertSame(edited, receiver.__putAll(edited));
    assertSame(reversed, receiver.__putAll(reversed));
    assertSame("c", receiver.get(third));
  }

  @Test
  public void oneSidedBranchesAreKeptAndEditsOnTheSamePathAreCombined() {
    // 0 and 32 share root slot 0, and 1 and 33 share root slot 1, so that each map holds a child
    // that the other one lacks.
    final Map.Immutable<Integer, Integer> left = PersistentTrieMap.of(0, 10, 32, 20);
    final Map.Immutable<Integer, Integer> right = PersistentTrieMap.of(1, 30, 33, 40);

    final Map.Immutable<Integer, Integer> union = left.__putAll(right);
    assertSame(rootOf(left).getNode(0), rootOf(union).getNode(0));
    assertSame(rootOf(right).getNode(0), rootOf(union).getNode(1));

    // 1024 and 0 share the first two partitions.
    final Map.Immutable<Integer, Integer> receiver = left.__put(1024, 50);
    final Map.Immutable<Integer, Integer> edited = left.__put(0, 60);
    final Map.Immutable<Integer, Integer> combined = receiver.__putAll(edited);

    final HashMap<Integer, Integer> expected = new HashMap<>(receiver);
    expected.putAll(edited);
    assertEqualToReference(expected, combined);
    assertEquals(Integer.valueOf(10), receiver.get(0));
  }

  @Test
  public void inlineIncomingEntryReplacesTheValueInAChildOfTheReceiver() {
    // The receiver holds 0 and 32, 1 and 33, and 2 and 34 in children of root slots 0 to 2, where
    // the incoming maps hold their keys inline.
    final Map.Immutable<Integer, String> receiver =
        PersistentTrieMap.of(0, "a", 32, "b", 1, "c", 33, "d", 2, "e", 34, "f");

    for (String value : Arrays.asList("z", new String("a"))) {
      final Map.Immutable<Integer, String> incoming =
          PersistentTrieMap.of(0, value, 1, receiver.get(1), 2, receiver.get(2));

      assertSame(value, receiver.__putAll(incoming).get(0));
      assertSame(value, receiver.__mergeAll(incoming, (existing, next) -> next).get(0));
      assertSame("a", receiver.get(0));
    }
  }

  @Test
  public void muchSmallerIncomingMapAcrossCollisionAndBranchNodes() {
    final Map.Immutable<CollidableInteger, String> receiver = largeMapWithACollisionNode();
    final String unchanged = receiver.get(key(200, 200));

    // Two common keys and a new one in branch nodes, and a common and a new key with hash 7 in
    // the collision node.
    final Map.Immutable<CollidableInteger, String> incoming =
        PersistentTrieMap.of(
            key(100, 100),
            new String("v100"),
            key(200, 200),
            unchanged,
            key(5000, 5000),
            "new",
            key(3, 7),
            "collision",
            key(9000, 7),
            "new collision");

    verifyPutAll(receiver, incoming);
    assertSame(receiver, receiver.__putAll(PersistentTrieMap.of(key(200, 200), unchanged)));
  }

  // 4096 entries, 64 of them with hash 7 in a collision node. An incoming map below 128 entries
  // goes entry by entry.
  static Map.Immutable<CollidableInteger, String> largeMapWithACollisionNode() {
    Map.Immutable<CollidableInteger, String> map = PersistentTrieMap.of();
    for (int value = 0; value < 4096; value++) {
      map = map.__put(key(value, value < 64 ? 7 : value), new String("v" + value));
    }
    return map;
  }

  @Test
  public void rebuiltSubsetWithOneNewValueKeepsTheNodesOfTheReceiver() {
    final Map.Immutable<Integer, Integer> receiver = consecutiveKeys(4096);
    final Map.Immutable<Integer, Integer> subset = rebuiltHalfWithOneNewValue(receiver);

    final Map.Immutable<Integer, Integer> result = receiver.__putAll(subset);

    final HashMap<Integer, Integer> expected = new HashMap<>(receiver);
    expected.putAll(subset);
    assertEqualToReference(expected, result);
    assertTrue(newNodes(result, receiver, subset) <= depthOf(result));
  }

  @Test
  public void nodesThatBothOperandsHoldAlikeComeFromTheReceiver() {
    // The first five keys share root slot 1 and split at the next partition into a node for a and
    // a node for b. The sixth key lies inline in root slot 2.
    final int a = 1 | 1 << 5;
    final int b = 1 | 2 << 5;
    final CollidableInteger[] keys = {
      key(1, a | 1 << 10),
      key(2, a | 2 << 10),
      key(3, b | 1 << 10),
      key(4, b | 2 << 10),
      key(5, b | 3 << 10),
      key(6, 2)
    };
    Map.Immutable<CollidableInteger, String> receiver = PersistentTrieMap.of();
    for (CollidableInteger key : keys) {
      receiver = receiver.__put(key, new String("v" + key.value));
    }

    // The same key and value objects, without keys[4], and a new value for keys[5].
    Map.Immutable<CollidableInteger, String> incoming = PersistentTrieMap.of();
    for (int i = 0; i < 4; i++) {
      incoming = incoming.__put(keys[i], receiver.get(keys[i]));
    }
    incoming = incoming.__put(keys[5], "new");

    final Map.Immutable<CollidableInteger, String> result = receiver.__putAll(incoming);

    final HashMap<CollidableInteger, String> expected = new HashMap<>(receiver);
    expected.putAll(incoming);
    assertEqualToReference(expected, result);
    // Only the root is new: below root slot 1, the receiver's nodes for a and b already hold every
    // entry of both maps.
    assertEquals(1, newNodes(result, receiver, incoming));
  }

  @Test
  public void replacementsInNodesWithChildrenAtTheSignBit() {
    // The bits of childSlots select the root slots that get a child: slots 0, 15 and 31, or all
    // slots. Each child holds slot, slot + 32 and slot + 31 * 32, in its slots 0, 1 and 31.
    for (int childSlots : new int[] {0x80008001, -1}) {
      Map.Immutable<Integer, Integer> map = PersistentTrieMap.of();
      for (int slot = 0; slot < 32; slot++) {
        map = map.__put(slot, slot);
        if ((childSlots & 1 << slot) != 0) {
          map = map.__put(slot + 32, 1).__put(slot + 31 * 32, 2);
        }
      }

      for (int slot = 0; slot < 32; slot++) {
        final int key = (childSlots & 1 << slot) == 0 ? slot : slot + 31 * 32;
        final HashMap<Integer, Integer> expected = new HashMap<>(map);
        expected.put(key, -1);

        assertEqualToReference(expected, map.__putAll(PersistentTrieMap.of(key, -1)));
        // -5 and -6 are new keys in root slots 27 and 26. With them, the incoming map has three
        // entries, not below 1/32 of 96, the size of the receiver with a child in every slot. So
        // the overlay also traverses that receiver.
        assertEqualToReference(
            expected,
            map.__putAll(PersistentTrieMap.of(key, -1, -5, -5, -6, -6)).__remove(-5).__remove(-6));
        assertTrue(map.get(key) >= 0);
      }
    }
  }

  private static final class StableInstrumentedInteger extends InstrumentedInteger
      implements StableHashCode {
    StableInstrumentedInteger(final int value, final int hash) {
      super(value, hash);
    }
  }

  @Test
  public void replacingAValueInAChildHashesTheStoredValueOnce() {
    final InstrumentedInteger old = new StableInstrumentedInteger(0, 2);
    final InstrumentedInteger next = new StableInstrumentedInteger(1, 3);
    // 1 and 33 share a root slot, where the incoming map holds 1 inline.
    final Map.Immutable<Integer, InstrumentedInteger> receiver =
        PersistentTrieMap.of(1, old, 33, old);
    final Map.Immutable<Integer, InstrumentedInteger> incoming = PersistentTrieMap.of(1, next);

    old.resetCalls();
    next.resetCalls();
    final Map.Immutable<Integer, InstrumentedInteger> result = receiver.__putAll(incoming);

    assertEquals(1, old.hashCodeCalls());
    assertEquals(1, next.hashCodeCalls());
    assertSame(next, result.get(1));
    assertEquals((1 ^ 3) + (33 ^ 2), result.hashCode());
  }

  @Test
  public void replacingAValueWithoutAStableHashCodeInAChildHashesNoValue() {
    final InstrumentedInteger old = new InstrumentedInteger(0, 2);
    final InstrumentedInteger next = new InstrumentedInteger(1, 3);
    final Map.Immutable<Integer, InstrumentedInteger> receiver =
        PersistentTrieMap.of(1, old, 33, old);
    final Map.Immutable<Integer, InstrumentedInteger> incoming = PersistentTrieMap.of(1, next);

    old.resetCalls();
    next.resetCalls();
    final Map.Immutable<Integer, InstrumentedInteger> result = receiver.__putAll(incoming);

    assertEquals(0, old.hashCodeCalls());
    assertEquals(0, next.hashCodeCalls());
    assertSame(next, result.get(1));
    assertEquals((1 ^ 3) + (33 ^ 2), result.hashCode());
  }

  @Test
  public void aSmallerReceiverHashesItsOwnValuesAndEachIncomingValueThatAResolverReplaces() {
    final InstrumentedInteger own = new StableInstrumentedInteger(0, 5);
    final InstrumentedInteger shared = new StableInstrumentedInteger(1, 7);
    final InstrumentedInteger replacement = new StableInstrumentedInteger(2, 9);
    final InstrumentedInteger[] others = new InstrumentedInteger[64];
    Map.Immutable<Integer, InstrumentedInteger> incoming = PersistentTrieMap.of(1, replacement);
    for (int i = 0; i < others.length; i++) {
      others[i] = new StableInstrumentedInteger(100 + i, 11 + i);
      incoming = incoming.__put(100 + i, others[i]);
    }
    final Map.Immutable<Integer, InstrumentedInteger> receiver =
        PersistentTrieMap.of(1, shared, 2, own);
    final HashMap<Integer, InstrumentedInteger> expected = new HashMap<>(receiver);
    expected.putAll(incoming);
    final int expectedHashCode = expected.hashCode();

    for (int round = 0; round < 3; round++) {
      final InstrumentedInteger fresh = new StableInstrumentedInteger(3, 13);
      own.resetCalls();
      shared.resetCalls();
      replacement.resetCalls();
      for (InstrumentedInteger other : others) {
        other.resetCalls();
      }

      final Map.Immutable<Integer, InstrumentedInteger> result;
      if (round == 0) {
        result = receiver.__putAll(incoming);
      } else if (round == 1) {
        result = receiver.__mergeAll(incoming, (existing, value) -> value);
      } else {
        result = receiver.__mergeAll(incoming, (existing, value) -> fresh);
      }

      final String name = round == 0 ? "__putAll" : "__mergeAll, resolver " + round;
      assertEquals(name + ": the value that only the receiver holds", 1, own.hashCodeCalls());
      assertEquals(name + ": the receiver value of the common key", 0, shared.hashCodeCalls());
      assertEquals(name + ": the incoming value of the common key", round == 2 ? 1 : 0,
          replacement.hashCodeCalls());
      assertEquals(name + ": the resolved value", round == 2 ? 1 : 0, fresh.hashCodeCalls());
      for (InstrumentedInteger other : others) {
        assertEquals(name + ": a value that only the incoming map holds", 0,
            other.hashCodeCalls());
      }
      final HashMap<Integer, InstrumentedInteger> reference = new HashMap<>(expected);
      if (round == 2) {
        reference.put(1, fresh);
      }
      assertEquals(name, reference, result);
      assertEquals(name + " hashCode", reference.hashCode(), result.hashCode());
      assertEquals(name + " size", reference.size(), result.size());
    }
    assertEquals(expectedHashCode, receiver.__putAll(incoming).hashCode());
  }

  private static Map.Immutable<Object, Object> withIntegers(
      final Map.Immutable<Object, Object> map, final int skippedRootSlot) {
    Map.Immutable<Object, Object> result = map;
    for (int key = 100; key < 164; key++) {
      if ((key & 31) != skippedRootSlot) {
        result = result.__put(key, key + 1000);
      }
    }
    return result;
  }

  @Test
  public void aSmallerReceiverHashesNoValueWithoutAStableHashCode() {
    final InstrumentedInteger unstable = new InstrumentedInteger(1, 11);
    final InstrumentedInteger incomingOnly = new StableInstrumentedInteger(4, 13);

    final Map.Immutable<Object, Object> inline = PersistentTrieMap.of(1, unstable, 2, 2);
    final Map.Immutable<Object, Object> subtree = PersistentTrieMap.of(1, unstable, 33, 33, 2, 2);
    final Map.Immutable<Object, Object> stable = PersistentTrieMap.of(2, 2, 3, 3);
    final Map.Immutable<Object, Object> incoming =
        withIntegers(PersistentTrieMap.of(2, 20, 4, incomingOnly), -1);
    final Map.Immutable<Object, Object> incomingBesideSlot1 =
        withIntegers(PersistentTrieMap.of(2, 20, 4, incomingOnly), 1);
    final Map.Immutable<Object, Object> incomingWithUnstable =
        withIntegers(PersistentTrieMap.of(2, unstable, 4, incomingOnly), -1);

    unstable.resetCalls();
    incomingOnly.resetCalls();
    final PersistentTrieMap<Object, Object> keptInline =
        (PersistentTrieMap<Object, Object>) inline.__putAll(incoming);
    assertEquals("a receiver entry", 0, unstable.hashCodeCalls());
    assertEquals("a receiver entry: the incoming-only value", 0, incomingOnly.hashCodeCalls());
    assertEquals("a receiver entry", 1, keptInline.unstableValueCount());

    final PersistentTrieMap<Object, Object> keptSubtree =
        (PersistentTrieMap<Object, Object>) subtree.__putAll(incomingBesideSlot1);
    assertEquals("a receiver subtree", 0, unstable.hashCodeCalls());
    assertEquals("a receiver subtree: the incoming-only value", 0, incomingOnly.hashCodeCalls());
    assertEquals("a receiver subtree", 1, keptSubtree.unstableValueCount());

    final PersistentTrieMap<Object, Object> resolved =
        (PersistentTrieMap<Object, Object>)
            stable.__mergeAll(incomingWithUnstable, (existing, value) -> "new");
    assertEquals("a resolved incoming value", 0, unstable.hashCodeCalls());
    assertEquals("a resolved incoming value: the incoming-only value", 0,
        incomingOnly.hashCodeCalls());
    assertEquals("a resolved incoming value", 0, resolved.unstableValueCount());

    final HashMap<Object, Object> expected = new HashMap<>(inline);
    expected.putAll(incoming);
    assertEquals(expected, keptInline);
    expected.remove(1);
    assertEquals("the cached sum without the unstable entry", expected.hashCode(),
        keptInline.__remove(1).hashCode());
    final HashMap<Object, Object> expectedSubtree = new HashMap<>(subtree);
    expectedSubtree.putAll(incomingBesideSlot1);
    assertEquals(expectedSubtree, keptSubtree);
    expectedSubtree.remove(1);
    assertEquals("the cached sum without the unstable entry", expectedSubtree.hashCode(),
        keptSubtree.__remove(1).hashCode());
    final HashMap<Object, Object> expectedResolved = new HashMap<>(incomingWithUnstable);
    expectedResolved.put(2, "new");
    expectedResolved.put(3, 3);
    assertEquals(expectedResolved, resolved);
    assertEquals("the cached sum", expectedResolved.hashCode(), resolved.hashCode());
  }

  @Test
  public void aReceiverAboveAThirdOfTheIncomingSizeHashesNoValueThatTheResolverKeeps() {
    final InstrumentedInteger[] values = new InstrumentedInteger[40];
    Map.Immutable<Object, Object> receiver = PersistentTrieMap.of();
    Map.Immutable<Object, Object> incoming = PersistentTrieMap.of();
    for (int i = 0; i < values.length; i++) {
      values[i] = new StableInstrumentedInteger(i, 3 * i);
      receiver = receiver.__put(i, values[i]);
      incoming = incoming.__put(i, -i);
    }
    for (int i = 0; i < 64; i++) {
      incoming = incoming.__put(1000 + i, i);
    }
    for (InstrumentedInteger value : values) {
      value.resetCalls();
    }

    final Map.Immutable<Object, Object> result =
        receiver.__mergeAll(incoming, (existing, value) -> existing);
    for (InstrumentedInteger value : values) {
      assertEquals("a receiver value that the resolver keeps", 0, value.hashCodeCalls());
    }
    final HashMap<Object, Object> expected = new HashMap<>(incoming);
    expected.putAll(receiver);
    assertEquals(expected, result);
    assertEquals(expected.hashCode(), result.hashCode());
  }

  @Test
  public void aSmallerReceiverKeepsTheCollidingKeysThatTheIncomingMapLacks() {
    // c0, c1 and c2 share a hash code, so the receiver holds them in a collision node.
    final CollidableInteger c0 = key(0, 6);
    final CollidableInteger c1 = key(1, 6);
    final CollidableInteger c2 = key(2, 6);
    final Map.Immutable<Object, Object> receiver =
        PersistentTrieMap.of(c0, 1000, c1, 1001, c2, 1002);
    final InstrumentedInteger[] others = new InstrumentedInteger[40];
    Map.Immutable<Object, Object> incoming = PersistentTrieMap.of(key(0, 6), 2000);
    for (int i = 0; i < others.length; i++) {
      others[i] = new StableInstrumentedInteger(i, 7 * i);
      incoming = incoming.__put(key(100 + i, 100 + i), others[i]);
    }
    final HashMap<Object, Object> expected = new HashMap<>(receiver);
    expected.putAll(incoming);
    final HashMap<Object, Object> merged = new HashMap<>(receiver);
    merged.put(c0, 3000);
    incoming.forEach(merged::putIfAbsent);
    for (InstrumentedInteger other : others) {
      other.resetCalls();
    }

    final Map.Immutable<Object, Object> result = receiver.__putAll(incoming);
    final Map.Immutable<Object, Object> mergedResult =
        receiver.__mergeAll(incoming, (existing, value) -> Integer.valueOf(3000));
    for (InstrumentedInteger other : others) {
      assertEquals("a value that only the incoming map holds", 0, other.hashCodeCalls());
    }

    assertEquals(expected, result);
    assertEquals(expected.hashCode(), result.hashCode());
    assertEquals(expected.size(), result.size());
    assertSame("the receiver's key object", c0,
        result.keySet().stream().filter(c0::equals).findFirst().get());
    assertEquals(merged, mergedResult);
    assertEquals("the resolved value of the common colliding key", merged.hashCode(),
        mergedResult.hashCode());
    assertEquals(merged.size(), mergedResult.size());
    assertSame("the receiver's key object", c0,
        mergedResult.keySet().stream().filter(c0::equals).findFirst().get());
  }

  @Test
  public void failingHashCodeOfAValueLeavesBothOperandsIntact() {
    final InstrumentedInteger old = new StableInstrumentedInteger(0, 2);
    final InstrumentedInteger next = new StableInstrumentedInteger(1, 3);
    // 1, 33 and 65 share root slot 1, so the update replaces a value inside a child node.
    final Map.Immutable<Integer, InstrumentedInteger> base =
        PersistentTrieMap.of(1, old, 33, old, 65, old);
    final Map.Immutable<Integer, InstrumentedInteger> update = PersistentTrieMap.of(1, next);

    for (InstrumentedInteger failing : new InstrumentedInteger[] {old, next}) {
      failing.failHashCode(true);
      assertThrows(InstrumentedInteger.HashCodeFailure.class, () -> base.__putAll(update));
      failing.failHashCode(false);
      assertSame(old, base.get(1));
      assertSame(next, update.get(1));
    }
    final Map.Immutable<Integer, InstrumentedInteger> expected = base.__put(1, next);
    assertEquals(expected, base.__putAll(update));
    assertEquals(expected.hashCode(), base.__putAll(update).hashCode());
  }

  @Test
  public void failingHashCodeOfAValueWithoutAStableHashCodeDoesNotFailTheCombination() {
    final InstrumentedInteger old = new InstrumentedInteger(0, 2);
    final InstrumentedInteger next = new InstrumentedInteger(1, 3);
    final Map.Immutable<Integer, InstrumentedInteger> base =
        PersistentTrieMap.of(1, old, 33, old, 65, old);
    final Map.Immutable<Integer, InstrumentedInteger> update = PersistentTrieMap.of(1, next);

    old.failHashCode(true);
    next.failHashCode(true);
    final Map.Immutable<Integer, InstrumentedInteger> result = base.__putAll(update);
    assertSame(next, result.get(1));
    assertSame(old, result.get(33));
    assertThrows(InstrumentedInteger.HashCodeFailure.class, result::hashCode);
    old.failHashCode(false);
    next.failHashCode(false);
    assertEquals(base.__put(1, next), result);
    assertEquals(base.__put(1, next).hashCode(), result.hashCode());
  }

  @Test
  public void foreignOperandsTakeTheElementwisePath() {
    final Map.Immutable<Integer, String> base = PersistentTrieMap.of(0, "a", 32, "b");

    final java.util.Map<Integer, String> foreign = Collections.singletonMap(32, "foreign");
    assertEquals("foreign", base.__putAll(foreign).get(32));
    assertEquals("b", base.get(32));
    assertSame(base, base.__putAll(Collections.singletonMap(0, base.get(0))));
  }

  static Map.Immutable<Integer, Integer> consecutiveKeys(final int size) {
    Map.Immutable<Integer, Integer> map = PersistentTrieMap.of();
    for (int i = 0; i < size; i++) {
      map = map.__put(i, i);
    }
    return map;
  }

  // Every other entry of the map, with its key and value objects, and one value replaced.
  static Map.Immutable<Integer, Integer> rebuiltHalfWithOneNewValue(
      final Map.Immutable<Integer, Integer> map) {
    Map.Immutable<Integer, Integer> half = PersistentTrieMap.of();
    int index = 0;
    for (java.util.Map.Entry<Integer, Integer> entry : map.entrySet()) {
      if (index++ % 2 == 0) {
        half = half.__put(entry.getKey(), entry.getValue());
      }
    }
    return half.__put(half.keyIterator().next(), -1);
  }

  // Counts the nodes of the result that neither operand holds.
  static <K, V> int newNodes(
      final Map.Immutable<K, V> result,
      final Map.Immutable<K, V> left,
      final Map.Immutable<K, V> right) {
    final java.util.Set<Object> nodes = nodesOf(result);
    nodes.removeAll(nodesOf(left));
    nodes.removeAll(nodesOf(right));
    return nodes.size();
  }

  static <K, V> int depthOf(final Map.Immutable<K, V> map) {
    return depthOf(rootOf(map));
  }

  private static <K, V> int depthOf(final PersistentTrieMap.CompactMapNode<K, V> node) {
    int depth = 0;
    for (int i = 0; i < node.nodeArity(); i++) {
      depth = Math.max(depth, depthOf(node.getNode(i)));
    }
    return depth + 1;
  }

  private static <K, V> java.util.Set<Object> nodesOf(final Map.Immutable<K, V> map) {
    final java.util.Set<Object> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
    final Deque<PersistentTrieMap.CompactMapNode<K, V>> pending = new ArrayDeque<>();
    pending.push(rootOf(map));
    while (!pending.isEmpty()) {
      final PersistentTrieMap.CompactMapNode<K, V> node = pending.pop();
      if (nodes.add(node)) {
        for (int i = 0; i < node.nodeArity(); i++) {
          pending.push(node.getNode(i));
        }
      }
    }
    return nodes;
  }

  /*
   * Compares the structural overlay with the entry-wise one, which a foreign operand selects,
   * and with java.util.HashMap.
   */
  private static void verifyPutAll(
      final Map.Immutable<CollidableInteger, String> left,
      final Map.Immutable<CollidableInteger, String> right) {
    final HashMap<CollidableInteger, String> leftBefore = new HashMap<>(left);
    final HashMap<CollidableInteger, String> rightBefore = new HashMap<>(right);
    final HashMap<CollidableInteger, String> expected = new HashMap<>(left);
    expected.putAll(right);

    final Map.Immutable<CollidableInteger, String> entrywise =
        left.__putAll(new LinkedHashMap<>(right));
    final Map.Immutable<CollidableInteger, String> actual = left.__putAll(right);

    assertEqualToReference(expected, actual);
    assertEquals(entrywise, actual);
    for (java.util.Map.Entry<CollidableInteger, String> entry : actual.entrySet()) {
      final CollidableInteger key = entry.getKey();
      assertSame(storedKey(leftBefore.containsKey(key) ? left : right, key), key);
      assertSame(entrywise.get(key), entry.getValue());
    }

    // A transient edit of the result must not reach the nodes that it shares with the operands.
    final Map.Transient<CollidableInteger, String> editor = actual.asTransient();
    if (!actual.isEmpty()) {
      editor.__remove(actual.keyIterator().next());
    }
    editor.__put(key(1000, 31), "edit");
    editor.freeze();

    assertEqualToReference(expected, actual);
    assertEqualToReference(leftBefore, left);
    assertEqualToReference(rightBefore, right);
  }

  static CollidableInteger storedKey(
      final Map.Immutable<CollidableInteger, String> map, final CollidableInteger probe) {
    for (CollidableInteger key : map.keySet()) {
      if (key.equals(probe)) {
        return key;
      }
    }
    throw new AssertionError(probe);
  }

  // Trie equality compares nodes, so the comparison with a rebuilt trie also checks the shape.
  private static <K, V> void assertEqualToReference(
      final java.util.Map<K, V> expected, final Map.Immutable<K, V> actual) {
    Map.Immutable<K, V> reference = PersistentTrieMap.of();
    for (java.util.Map.Entry<K, V> entry : expected.entrySet()) {
      reference = reference.__put(entry.getKey(), entry.getValue());
    }

    assertEquals(expected, actual);
    assertEquals(actual, expected);
    assertEquals(expected.hashCode(), actual.hashCode());
    assertEquals(reference, actual);
    assertEquals(actual, reference);
  }

  @SuppressWarnings("unchecked")
  static <K, V> PersistentTrieMap.CompactMapNode<K, V> rootOf(final Map.Immutable<K, V> map) {
    return (PersistentTrieMap.CompactMapNode<K, V>) ((PersistentTrieMap<K, V>) map).getRootNode();
  }
}
