/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.generators.CollidableInteger;
import io.usethesource.capsule.generators.InstrumentedInteger;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import org.junit.Test;

public class PersistentTrieMapMergeAllTest {

  // Two keys collide on hash 0. 32 differs from them first in the second partition, 1 << 30 and
  // Integer.MIN_VALUE only in the last one, and -1 takes root slot 31.
  private static final int[] HASHES = {0, 0, 32, 1 << 30, Integer.MIN_VALUE, -1};

  private static CollidableInteger key(final int value, final int hash) {
    return new CollidableInteger(value, hash);
  }

  @Test
  public void allPairsOfSmallTriesResolveEachCommonKeyOnce() {
    final int limit = 1 << HASHES.length;
    final CollidableInteger[] originals = new CollidableInteger[HASHES.length];
    final CollidableInteger[] probes = new CollidableInteger[HASHES.length];
    for (int i = 0; i < HASHES.length; i++) {
      originals[i] = key(i, HASHES[i]);
      probes[i] = key(i, HASHES[i]);
    }

    for (int l = 0; l < limit; l++) {
      Map.Immutable<CollidableInteger, Integer> left = PersistentTrieMap.of();
      for (int i = 0; i < HASHES.length; i++) {
        if ((l & 1 << i) != 0) {
          left = left.__put(originals[i], 100 + i);
        }
      }

      for (int r = 0; r < limit; r++) {
        // The reverse order of insertion reverses the collision node of keys 0 and 1.
        Map.Immutable<CollidableInteger, Integer> right = PersistentTrieMap.of();
        for (int i = HASHES.length - 1; i >= 0; i--) {
          if ((r & 1 << i) != 0) {
            right = right.__put(probes[i], 200 + i);
          }
        }

        // With a = 100 + i and b = 200 + i, 3 * a - b is 100 + 2 * i. For key 0, this is the
        // cached Integer 100 that the receiver holds, and for every other key a new value.
        final HashMap<CollidableInteger, Integer> expected = new HashMap<>(left);
        right.forEach((key, value) -> expected.merge(key, value, (a, b) -> 3 * a - b));

        final int[] seen = {0};
        final Map.Immutable<CollidableInteger, Integer> merged =
            left.__mergeAll(
                right,
                (a, b) -> {
                  final int id = a - 100;
                  assertEquals(200 + id, b.intValue());
                  assertEquals(0, seen[0] & 1 << id);
                  seen[0] |= 1 << id;
                  return 3 * a - b;
                });

        assertEquals(l & r, seen[0]);
        assertEqualToReference(expected, merged);
        for (CollidableInteger key : merged.keySet()) {
          assertSame((l & 1 << key.value) != 0 ? originals[key.value] : probes[key.value], key);
        }
      }
    }
  }

  @Test
  public void equalIncomingKeysAreRejectedBeforeTheFirstResolverCall() {
    final String first = new String("Aa");
    final String other = new String("Aa");

    for (Map.Immutable<String, Integer> receiver :
        Arrays.asList(
            PersistentTrieMap.<String, Integer>of(first, 1),
            AbstractSpecialisedImmutableMap.<String, Integer>mapOf(first, 1))) {
      final IdentityHashMap<String, Integer> incoming = new IdentityHashMap<>();
      incoming.put(first, 10);
      incoming.put(other, 20);

      final int[] calls = {0};
      assertThrows(
          IllegalArgumentException.class,
          () ->
              receiver.__mergeAll(
                  incoming,
                  (a, b) -> {
                    calls[0]++;
                    return a + b;
                  }));
      assertEquals(0, calls[0]);
      assertEquals(2, incoming.size());
      assertEqualToReference(Collections.singletonMap(first, 1), receiver);

      incoming.remove(first);
      // "BB" has the hash code of "Aa".
      incoming.put("BB", 30);
      final Map.Immutable<String, Integer> result = receiver.__mergeAll(incoming, (a, b) -> a - b);

      final HashMap<String, Integer> expected = new HashMap<>();
      expected.put(first, -19);
      expected.put("BB", 30);
      assertEqualToReference(expected, result);
      assertSame(first, result.keySet().stream().filter(first::equals).findFirst().get());
    }
  }

  @Test
  public void resolvedValueObjectIsStoredInCollisionNodesAndForForeignOperands() {
    final CollidableInteger stored = key(1, 0);
    final CollidableInteger equalKey = key(1, 0);
    final CollidableInteger other = key(2, 0);
    final String a = new String("same");
    final String b = new String("same");
    final String c = new String("same");

    final Map.Immutable<CollidableInteger, String> trie =
        PersistentTrieMap.of(stored, a, other, "second");
    final Map.Immutable<CollidableInteger, String> small =
        AbstractSpecialisedImmutableMap.mapOf(stored, a);
    final Map.Immutable<CollidableInteger, String> incoming =
        PersistentTrieMap.of(other, "another", equalKey, b);

    for (Map.Immutable<CollidableInteger, String> receiver : Arrays.asList(trie, small)) {
      for (java.util.Map<CollidableInteger, String> rhs :
          Arrays.asList(incoming, new HashMap<>(incoming))) {
        final Map.Immutable<CollidableInteger, String> result =
            receiver.__mergeAll(
                rhs,
                (l, r) -> {
                  if (r != b) {
                    return r;
                  }
                  assertSame(a, l);
                  return c;
                });

        assertSame(c, result.get(stored));
        for (CollidableInteger key : result.keySet()) {
          if (key.equals(stored)) {
            assertSame(stored, key);
          }
        }
        assertSame(a, receiver.get(equalKey));
        assertSame(b, rhs.get(stored));
      }
    }
  }

  @Test
  public void incomingMapOfSubtypesAndResolverOfSupertypesAreAccepted() {
    final Map.Immutable<Number, Number> wide = PersistentTrieMap.of(1, 5L);
    assertEquals(
        3L,
        wide.__mergeAll(
                Collections.singletonMap(1, 2),
                (Number l, Number r) -> l.longValue() - r.longValue())
            .get(1));
  }

  @Test
  public void receiverIsReturnedIfTheResolverKeepsEveryValue() {
    final Map.Immutable<Integer, String> trie = PersistentTrieMap.of(1, "a", 2, "b", 3, "c");
    final Map.Immutable<Integer, String> small = AbstractSpecialisedImmutableMap.mapOf(1, "a");

    for (Map.Immutable<Integer, String> receiver : Arrays.asList(trie, small)) {
      assertSame(receiver, receiver.__mergeAll(receiver, (existing, incoming) -> existing));
      assertSame(
          receiver,
          receiver.__mergeAll(Collections.singletonMap(1, "x"), (existing, incoming) -> existing));
      assertSame(receiver, receiver.__mergeAll(Collections.emptyMap(), (l, r) -> r));
    }
    assertSame(
        trie,
        trie.__mergeAll(
            PersistentTrieMap.of(1, "z", 2, "y", 3, "x"), (existing, incoming) -> existing));
  }

  @Test
  public void collisionNodeWithTheResolvedEntriesOfTheIncomingMapIsItsNode() {
    // 1, 2 and 3 collide on hash 0.
    final Map.Immutable<CollidableInteger, String> fewer =
        PersistentTrieMap.of(key(1, 0), "a", key(2, 0), "b");
    final Map.Immutable<CollidableInteger, String> more = fewer.__put(key(3, 0), "c");

    assertSame(more, fewer.__mergeAll(more, (existing, incoming) -> incoming));
  }

  @Test
  public void matchingCollisionKeysAloneDoNotAllowReuseOfTheIncomingNode() {
    final CollidableInteger first = key(1, 0);
    final CollidableInteger second = key(2, 0);
    final Map.Immutable<CollidableInteger, String> receiver =
        PersistentTrieMap.of(first, "a", second, "b");
    final Map.Immutable<CollidableInteger, String> incoming = receiver.__put(second, "c");
    final String resolved = new String("c");

    final Map.Immutable<CollidableInteger, String> result =
        receiver.__mergeAll(incoming, (old, next) -> old == next ? old : resolved);

    assertSame(resolved, result.get(second));
    assertSame("c", incoming.get(second));
    assertSame("b", receiver.get(second));
    assertEquals(incoming.hashCode(), result.hashCode());
  }

  @Test
  public void sharedCollisionNodeNeedsNoKeyComparisonButStillCallsTheResolver() {
    final int bucketSize = 64;

    // All keys but one collide.
    Map.Immutable<InstrumentedInteger, Integer> left = PersistentTrieMap.of();
    for (int i = 0; i < bucketSize; i++) {
      left = left.__put(new InstrumentedInteger(i, 0), 1000 + i);
    }
    final InstrumentedInteger outside = new InstrumentedInteger(-1, 1);
    left = left.__put(outside, 7);
    final Map.Immutable<InstrumentedInteger, Integer> right = left.__put(outside, 8);

    final List<InstrumentedInteger> keys = new ArrayList<>(right.keySet());
    Map.Immutable<InstrumentedInteger, Integer> rebuilt = PersistentTrieMap.of();
    for (InstrumentedInteger key : keys) {
      rebuilt = rebuilt.__put(key, right.get(key));
    }
    Collections.reverse(keys);
    Map.Immutable<InstrumentedInteger, Integer> reversed = PersistentTrieMap.of();
    for (InstrumentedInteger key : keys) {
      reversed = reversed.__put(key, right.get(key));
    }

    for (Map.Immutable<InstrumentedInteger, Integer> operand :
        Arrays.asList(left, right, rebuilt, reversed)) {
      final int[] calls = {0};
      keys.forEach(InstrumentedInteger::resetCalls);
      final Map.Immutable<InstrumentedInteger, Integer> result =
          left.__mergeAll(
              operand,
              (a, b) -> {
                calls[0]++;
                return b;
              });

      assertEquals(bucketSize + 1, calls[0]);
      // Only a collision node in another order needs equals to find each key.
      if (operand != reversed) {
        assertEquals(0, keys.stream().mapToInt(InstrumentedInteger::equalsCalls).sum());
      }
      assertEqualToReference(new HashMap<>(operand), result);
    }

    final Map.Immutable<InstrumentedInteger, Integer> doubled = left.__mergeAll(left, Integer::sum);
    for (InstrumentedInteger key : left.keySet()) {
      assertEquals(2 * left.get(key), doubled.get(key).intValue());
    }
  }

  @Test
  public void smallIncomingOperandResolvesOnDeepPaths() {
    final CollidableInteger collision = key(1, 0);
    final CollidableInteger sibling = key(2, 0);
    // 1 << 30 differs from hash 0 only in the last partition, next to the collision node.
    final CollidableInteger deep = key(3, 1 << 30);
    final String a = new String("equal");
    final String b = new String("equal");

    final Map.Immutable<CollidableInteger, String> left =
        PersistentTrieMap.<CollidableInteger, String>of(collision, a, sibling, "sibling")
            .__put(deep, "deep")
            .__put(key(4, 1), "root");

    // The second incoming key equals deep, or is a new key in the collision node.
    for (CollidableInteger second : Arrays.asList(key(3, 1 << 30), key(5, 0))) {
      final Map.Immutable<CollidableInteger, String> right =
          PersistentTrieMap.of(key(1, 0), b, second, "right");

      final int[] calls = {0};
      final Map.Immutable<CollidableInteger, String> result =
          left.__mergeAll(
              right,
              (old, next) -> {
                calls[0]++;
                return next;
              });

      assertEquals(second.equals(deep) ? 2 : 1, calls[0]);
      assertSame(b, result.get(collision));
      assertSame(a, left.get(collision));

      final HashMap<CollidableInteger, String> expected = new HashMap<>(left);
      expected.putAll(right);
      assertEqualToReference(expected, result);
      for (CollidableInteger key : result.keySet()) {
        if (key.equals(collision)) {
          assertSame(collision, key);
        }
      }
    }
  }

  @Test
  public void muchSmallerIncomingMapResolvesEachCommonKeyOnce() {
    final Map.Immutable<CollidableInteger, String> receiver =
        PersistentTrieMapOverlayTest.largeMapWithACollisionNode();
    final String unchanged = receiver.get(key(200, 200));
    // Two common keys and a new one in branch nodes, and a common and a new key with hash 7 in
    // the collision node.
    final Map.Immutable<CollidableInteger, String> incoming =
        PersistentTrieMap.of(
            key(100, 100),
            "w100",
            key(200, 200),
            "w200",
            key(5000, 5000),
            "new",
            key(3, 7),
            "w3",
            key(9000, 7),
            "new collision");

    final int[] calls = {0};
    final Map.Immutable<CollidableInteger, String> result =
        receiver.__mergeAll(
            incoming,
            (existing, next) -> {
              calls[0]++;
              return next.equals("w200") ? existing : existing + next;
            });

    final HashMap<CollidableInteger, String> expected = new HashMap<>(receiver);
    incoming.forEach((key, value) ->
        expected.merge(
            key, value, (existing, next) -> next.equals("w200") ? existing : existing + next));
    assertEquals(3, calls[0]);
    assertEqualToReference(expected, result);
    assertSame(unchanged, result.get(key(200, 200)));
    for (CollidableInteger key : result.keySet()) {
      if (receiver.containsKey(key)) {
        assertSame(PersistentTrieMapOverlayTest.storedKey(receiver, key), key);
      }
    }
    assertSame(
        receiver,
        receiver.__mergeAll(
            incoming.__remove(key(5000, 5000)).__remove(key(9000, 7)),
            (existing, next) -> existing));
  }

  @Test
  public void rebuiltSubsetWithOneNewValueKeepsTheNodesOfTheReceiver() {
    final Map.Immutable<Integer, Integer> receiver =
        PersistentTrieMapOverlayTest.consecutiveKeys(4096);
    final Map.Immutable<Integer, Integer> subset =
        PersistentTrieMapOverlayTest.rebuiltHalfWithOneNewValue(receiver);

    final Map.Immutable<Integer, Integer> result =
        receiver.__mergeAll(subset, (existing, incoming) -> incoming);

    final HashMap<Integer, Integer> expected = new HashMap<>(receiver);
    expected.putAll(subset);
    assertEqualToReference(expected, result);
    assertTrue(
        PersistentTrieMapOverlayTest.newNodes(result, receiver, subset)
            <= PersistentTrieMapOverlayTest.depthOf(result));
  }

  @Test
  public void oneSidedBranchesAreKeptWithoutCallingTheResolver() {
    // 0 and 32 share root slot 0, and 1 and 33 share root slot 1, so that each map holds a child
    // that the other one lacks.
    final Map.Immutable<Integer, Integer> left = PersistentTrieMap.of(0, 5, 32, 6);
    final Map.Immutable<Integer, Integer> right = PersistentTrieMap.of(1, 7, 33, 8);

    final Map.Immutable<Integer, Integer> result =
        left.__mergeAll(
            right,
            (a, b) -> {
              throw new AssertionError("no common key");
            });

    assertSame(rootOf(left).getNode(0), rootOf(result).getNode(0));
    assertSame(rootOf(right).getNode(0), rootOf(result).getNode(1));
    final HashMap<Integer, Integer> expected = new HashMap<>(left);
    expected.putAll(right);
    assertEqualToReference(expected, result);
    assertSame(left, left.__mergeAll(Collections.emptyMap(), Integer::sum));
    assertSame(left, PersistentTrieMap.<Integer, Integer>of().__mergeAll(left, Integer::sum));
  }

  @Test
  public void failuresLeaveBothOperandsAvailable() {
    final Map.Immutable<CollidableInteger, Integer> input =
        PersistentTrieMap.of(key(0, 0), 1, key(1, 0), 2);
    final java.util.Map<CollidableInteger, Integer> snapshot = new HashMap<>(input);

    for (java.util.Map<CollidableInteger, Integer> rhs : Arrays.asList(input, snapshot)) {
      final int[] calls = {0};
      final RuntimeException failure = new IllegalArgumentException("resolver");
      assertSame(
          failure,
          assertThrows(
              RuntimeException.class,
              () ->
                  input.__mergeAll(
                      rhs,
                      (a, b) -> {
                        assertTrue(input.containsValue(a));
                        if (++calls[0] == 2) {
                          throw failure;
                        }
                        return -1;
                      })));
      assertEquals(2, calls[0]);
      final Map.Immutable<CollidableInteger, Integer> nulls = input.__mergeAll(rhs, (a, b) -> null);
      assertEquals(snapshot.keySet(), nulls.keySet());
      assertTrue(nulls.values().stream().allMatch(Objects::isNull));

      assertEquals(snapshot, rhs);
      assertEqualToReference(snapshot, input);
      assertEqualToReference(snapshot, input.__mergeAll(rhs, (a, b) -> b));
    }

    assertThrows(NullPointerException.class, () -> input.__mergeAll(null, Integer::sum));
    assertThrows(NullPointerException.class, () -> input.__mergeAll(Collections.emptyMap(), null));
    assertEquals(
        Integer.valueOf(1),
        input.__mergeAll(Collections.singletonMap(null, 1), Integer::sum).get(null));
    final Map.Immutable<CollidableInteger, Integer> nullValue =
        input.__mergeAll(Collections.singletonMap(key(0, 0), null), (a, b) -> b);
    assertTrue(nullValue.containsKey(key(0, 0)));
    assertNull(nullValue.get(key(0, 0)));
    assertEqualToReference(snapshot, input);
  }

  @Test
  public void resolverFailuresForAMuchSmallerIncomingMapLeaveTheReceiverIntact() {
    // An incoming map below 1/32 of the receiver goes entry by entry.
    final Map.Immutable<CollidableInteger, Integer> receiver = sixtyFourEntries();
    final HashMap<CollidableInteger, Integer> expected = new HashMap<>(receiver);
    final Map.Immutable<CollidableInteger, Integer> incoming = PersistentTrieMap.of(key(5, 5), 50);
    final RuntimeException failure = new IllegalArgumentException("resolver");

    assertSame(
        failure,
        assertThrows(
            RuntimeException.class,
            () ->
                receiver.__mergeAll(
                    incoming,
                    (a, b) -> {
                      throw failure;
                    })));
    final Map.Immutable<CollidableInteger, Integer> nulls =
        receiver.__mergeAll(incoming, (a, b) -> null);
    assertTrue(nulls.containsKey(key(5, 5)));
    assertNull(nulls.get(key(5, 5)));
    assertEqualToReference(expected, receiver);
    assertEquals(Integer.valueOf(55), receiver.__mergeAll(incoming, Integer::sum).get(key(5, 5)));
  }

  private static Map.Immutable<CollidableInteger, Integer> sixtyFourEntries() {
    Map.Immutable<CollidableInteger, Integer> map = PersistentTrieMap.of();
    for (int i = 0; i < 64; i++) {
      map = map.__put(key(i, i), i);
    }
    return map;
  }

  @Test
  public void deserializedResultsOfCollisionAndBranchNodesAreEditable() throws Exception {
    // "Aa" and "BB" have the same hash code, so the results hold both kinds of nodes.
    final Map.Immutable<String, Integer> seed =
        PersistentTrieMap.<String, Integer>of("Aa", 2, "BB", 3).__put("branch", 4);
    final Map.Immutable<String, Integer> incoming = seed.__put("Aa", 7).__put("new", 1);

    final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream stream = new ObjectOutputStream(bytes)) {
      stream.writeObject(seed);
      stream.writeObject(seed.__putAll(incoming));
      stream.writeObject(seed.__mergeAll(incoming, Integer::sum));
    }

    final List<java.util.Map<String, Integer>> expectations = new ArrayList<>();
    expectations.add(mapOf("Aa", 2, "BB", 3, "branch", 4));
    expectations.add(mapOf("Aa", 7, "BB", 3, "branch", 4, "new", 1));
    expectations.add(mapOf("Aa", 9, "BB", 6, "branch", 8, "new", 1));

    try (ObjectInputStream stream =
        new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      for (java.util.Map<String, Integer> expected : expectations) {
        @SuppressWarnings("unchecked")
        final Map.Immutable<String, Integer> restored =
            (Map.Immutable<String, Integer>) stream.readObject();

        final Map.Transient<String, Integer> editor = restored.asTransient();
        editor.__remove("Aa");
        assertEquals(expected.size() - 1, editor.freeze().size());
        assertEqualToReference(expected, restored);
      }
    }
  }

  @Test
  public void retainedVersionsSurviveEditsOfDescendants() {
    final Random random = new Random(0xcab5e);
    final List<Map.Immutable<CollidableInteger, Integer>> roots = new ArrayList<>();
    final List<HashMap<CollidableInteger, Integer>> models = new ArrayList<>();
    roots.add(PersistentTrieMap.of());
    models.add(new HashMap<>());

    for (int step = 0; step < 220; step++) {
      final int from = random.nextInt(roots.size());
      final Map.Immutable<CollidableInteger, Integer> left = roots.get(from);
      final Map.Immutable<CollidableInteger, Integer> right = roots.get(roots.size() - 1);
      final HashMap<CollidableInteger, Integer> model = new HashMap<>(models.get(from));
      final HashMap<CollidableInteger, Integer> incoming =
          new HashMap<>(models.get(models.size() - 1));

      final Map.Immutable<CollidableInteger, Integer> result;
      if ((step & 1) == 0) {
        result = left.__mergeAll(right, (a, b) -> a - b);
        incoming.forEach((k, v) -> model.merge(k, v, (a, b) -> a - b));
      } else {
        result = left.__putAll(right);
        model.putAll(incoming);
      }

      final Map.Transient<CollidableInteger, Integer> inserting = result.asTransient();
      final Map.Transient<CollidableInteger, Integer> removing = result.asTransient();
      final int id = random.nextInt(32);
      // Ids below 8 collide on hash 0, and larger ids differ from hash 0 only above bit 25, so
      // that all keys lie on the path to the collision node.
      final CollidableInteger key = key(id, id < 8 ? 0 : id << 26);
      inserting.__put(key, step);
      removing.__remove(key);
      final Map.Immutable<CollidableInteger, Integer> inserted = inserting.freeze();
      final Map.Immutable<CollidableInteger, Integer> removed = removing.freeze();

      final HashMap<CollidableInteger, Integer> plus = new HashMap<>(model);
      plus.put(key, step);
      final HashMap<CollidableInteger, Integer> minus = new HashMap<>(model);
      minus.remove(key);

      assertEqualToReference(model, result);
      roots.add(removed);
      models.add(minus);
      roots.add(inserted);
      models.add(plus);

      for (int n :
          new int[] {from, random.nextInt(roots.size()), roots.size() - 2, roots.size() - 1}) {
        assertEqualToReference(models.get(n), roots.get(n));
      }
    }

    for (int i = 0; i < roots.size(); i++) {
      assertEqualToReference(models.get(i), roots.get(i));
    }
  }

  private static java.util.Map<String, Integer> mapOf(final Object... keyValuePairs) {
    final java.util.Map<String, Integer> map = new HashMap<>();
    for (int i = 0; i < keyValuePairs.length; i += 2) {
      map.put((String) keyValuePairs[i], (Integer) keyValuePairs[i + 1]);
    }
    return map;
  }

  // Trie equality compares nodes, so the comparison with a rebuilt trie also checks the shape.
  private static <K, V> void assertEqualToReference(
      final java.util.Map<K, V> expected, final Map.Immutable<K, V> actual) {
    Map.Immutable<K, V> reference = PersistentTrieMap.of();
    for (java.util.Map.Entry<K, V> entry : expected.entrySet()) {
      reference = reference.__put(entry.getKey(), entry.getValue());
    }

    assertEquals(expected.size(), actual.size());
    assertEquals(expected, actual);
    assertEquals(actual, expected);
    assertEquals(expected.hashCode(), actual.hashCode());
    if (actual instanceof PersistentTrieMap) {
      assertEquals(reference, actual);
      assertEquals(actual, reference);
    }
  }

  @SuppressWarnings("unchecked")
  private static <K, V> PersistentTrieMap.CompactMapNode<K, V> rootOf(
      final Map.Immutable<K, V> map) {
    return (PersistentTrieMap.CompactMapNode<K, V>) ((PersistentTrieMap<K, V>) map).getRootNode();
  }
}
