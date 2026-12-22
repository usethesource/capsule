/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.SerializationStreams.deserialize;
import static io.usethesource.capsule.SerializationStreams.serialize;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.BinaryRelation;
import io.usethesource.capsule.Map;
import io.usethesource.capsule.Set;
import io.usethesource.capsule.SetMultimap;
import io.usethesource.capsule.generators.CollidableInteger;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.function.BiFunction;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;

public class NullKeysElementsAndValuesTest {

  private static final Object NOTHING = null;

  private static final Object[] HASH_ZERO = {
      0, "", 0L, 0.0, (short) 0, (byte) 0, '\0', new CollidableInteger(7, 0),
      new CollidableInteger(8, 0)};

  private static Object key(Random random) {
    final int kind = random.nextInt(20);
    if (kind == 0) {
      return null;
    }
    if (kind <= 2) {
      return HASH_ZERO[random.nextInt(HASH_ZERO.length)];
    }
    return random.nextInt(300);
  }

  private static Object value(Random random) {
    final int kind = random.nextInt(6);
    if (kind == 0) {
      return null;
    }
    return kind % 2 == 0 ? (Object) random.nextInt(50) : "v" + random.nextInt(50);
  }

  private static int count(Iterator<?> it) {
    int count = 0;
    while (it.hasNext()) {
      it.next();
      count++;
    }
    return count;
  }

  private static void checkSet(String name, java.util.Set<Object> oracle, Set<Object> set)
      throws Exception {
    assertEquals(name + " size", oracle.size(), set.size());
    assertEquals(name, oracle, set);
    assertEquals(name + " reversed", set, oracle);
    assertEquals(name + " hashCode", oracle.hashCode(), set.hashCode());
    assertEquals(name + " iterated", oracle.size(), count(set.iterator()));
    assertEquals(name + " contains null", oracle.contains(null), set.contains(null));
    for (Object element : HASH_ZERO) {
      assertEquals(name + " contains " + element, oracle.contains(element), set.contains(element));
    }
    set.toString();
    if (set instanceof Set.Immutable) {
      final Object copy = deserialize(serialize((Set.Immutable<Object>) set));
      assertEquals(name + " read back", oracle, copy);
    }
  }

  private static void checkMap(String name, java.util.Map<Object, Object> oracle,
      Map<Object, Object> map) throws Exception {
    assertEquals(name + " size", oracle.size(), map.size());
    assertEquals(name, oracle, map);
    assertEquals(name + " reversed", map, oracle);
    assertEquals(name + " hashCode", oracle.hashCode(), map.hashCode());
    assertEquals(name + " iterated", oracle.size(), count(map.entryIterator()));
    assertEquals(name + " containsKey null", oracle.containsKey(null), map.containsKey(null));
    assertEquals(name + " get null", oracle.get(null), map.get(null));
    assertEquals(name + " getOrDefault null", oracle.getOrDefault(null, "default"),
        map.getOrDefault(null, "default"));
    assertEquals(name + " containsValue null", oracle.containsValue(null),
        map.containsValue(null));
    for (Object key : HASH_ZERO) {
      assertEquals(name + " get " + key, oracle.get(key), map.get(key));
      assertEquals(name + " containsKey " + key, oracle.containsKey(key), map.containsKey(key));
    }
    if (map instanceof PersistentTrieMap) {
      assertTrue(name + " caches", ((PersistentTrieMap<?, ?>) map).hasCachedHashCode());
    }
    map.toString();
    if (map instanceof Map.Immutable) {
      final Object copy = deserialize(serialize((Map.Immutable<Object, Object>) map));
      assertEquals(name + " read back", oracle, copy);
    }
  }

  @Test
  public void setsAgreeWithHashSet() throws Exception {
    int nullChecks = 0;
    for (long seed = 0; seed < 60; seed++) {
      final Random random = new Random(seed);
      final java.util.Set<Object> oracle = new HashSet<>();
      Set.Immutable<Object> set = PersistentTrieSet.of();
      Set.Transient<Object> builder = null;
      for (int step = 0; step < 300; step++) {
        final String name = "seed " + seed + ", step " + step;
        final int operation = random.nextInt(14);
        if (operation < 5) {
          final Object element = key(random);
          oracle.add(element);
          if (builder != null) {
            builder.__insert(element);
          } else {
            set = set.__insert(element);
          }
        } else if (operation < 8) {
          final Object element = key(random);
          oracle.remove(element);
          if (builder != null) {
            builder.__remove(element);
          } else {
            set = set.__remove(element);
          }
        } else if (operation < 9) {
          if (builder == null) {
            builder = set.asTransient();
          } else {
            set = builder.freeze();
            builder = null;
          }
        } else if (builder == null && operation < 12) {
          final java.util.Set<Object> other = new HashSet<>();
          for (int i = random.nextInt(40); i > 0; i--) {
            other.add(key(random));
          }
          final boolean trie = random.nextBoolean();
          final java.util.Set<Object> operand = trie ? PersistentTrieSet.of().__insertAll(other)
              : other;
          switch (random.nextInt(3)) {
            case 0:
              oracle.addAll(other);
              set = set.__insertAll(operand);
              break;
            case 1:
              oracle.retainAll(other);
              set = set.__retainAll(operand);
              break;
            default:
              oracle.removeAll(other);
              set = set.__removeAll(operand);
          }
        } else {
          checkSet(name, oracle, builder != null ? builder : set);
          if (oracle.contains(null)) {
            nullChecks++;
          }
        }
      }
      checkSet("seed " + seed + ", end", oracle, builder != null ? builder.freeze() : set);
    }
    assertTrue("checks of sets with null: " + nullChecks, nullChecks > 200);
  }

  @Test
  public void mapsAgreeWithHashMap() throws Exception {
    final List<BiFunction<Object, Object, Object>> resolvers = Arrays.asList(
        (existing, incoming) -> existing, (existing, incoming) -> incoming,
        (existing, incoming) -> null, (existing, incoming) -> "resolved");
    int nullKeyChecks = 0;
    int nullValueChecks = 0;
    for (long seed = 0; seed < 60; seed++) {
      final Random random = new Random(seed);
      final java.util.Map<Object, Object> oracle = new HashMap<>();
      Map.Immutable<Object, Object> map = PersistentTrieMap.of();
      Map.Transient<Object, Object> builder = null;
      for (int step = 0; step < 300; step++) {
        final String name = "seed " + seed + ", step " + step;
        final int operation = random.nextInt(14);
        if (operation < 5) {
          final Object key = key(random);
          final Object value = value(random);
          oracle.put(key, value);
          if (builder != null) {
            builder.__put(key, value);
          } else {
            map = map.__put(key, value);
          }
        } else if (operation < 8) {
          final Object key = key(random);
          oracle.remove(key);
          if (builder != null) {
            builder.__remove(key);
          } else {
            map = map.__remove(key);
          }
        } else if (operation < 9) {
          if (builder == null) {
            builder = map.asTransient();
          } else {
            map = builder.freeze();
            builder = null;
          }
        } else if (builder == null && operation < 12) {
          final java.util.Map<Object, Object> other = new HashMap<>();
          for (int i = random.nextInt(40); i > 0; i--) {
            other.put(key(random), value(random));
          }
          final java.util.Map<Object, Object> operand =
              random.nextBoolean() ? PersistentTrieMap.of().__putAll(other) : other;
          if (random.nextBoolean()) {
            oracle.putAll(other);
            map = map.__putAll(operand);
          } else {
            final BiFunction<Object, Object, Object> resolver =
                resolvers.get(random.nextInt(resolvers.size()));
            for (java.util.Map.Entry<Object, Object> entry : other.entrySet()) {
              oracle.put(entry.getKey(), oracle.containsKey(entry.getKey())
                  ? resolver.apply(oracle.get(entry.getKey()), entry.getValue())
                  : entry.getValue());
            }
            map = map.__mergeAll(operand, resolver);
          }
        } else {
          checkMap(name, oracle, builder != null ? builder : map);
          if (oracle.containsKey(null)) {
            nullKeyChecks++;
          }
          if (oracle.containsValue(null)) {
            nullValueChecks++;
          }
        }
      }
      checkMap("seed " + seed + ", end", oracle, builder != null ? builder.freeze() : map);
    }
    assertTrue("checks of maps with a null key: " + nullKeyChecks, nullKeyChecks > 200);
    assertTrue("checks of maps with a null value: " + nullValueChecks, nullValueChecks > 200);
  }

  private static void checkMultimap(String name,
      java.util.Map<Object, java.util.Set<Object>> oracle, SetMultimap<Object, Object> multimap)
      throws Exception {
    int tuples = 0;
    for (java.util.Map.Entry<Object, java.util.Set<Object>> entry : oracle.entrySet()) {
      tuples += entry.getValue().size();
      assertEquals(name + " get " + entry.getKey(), entry.getValue(),
          multimap.get(entry.getKey()));
      for (Object value : entry.getValue()) {
        assertTrue(name + " containsEntry " + entry.getKey() + " " + value,
            multimap.containsEntry(entry.getKey(), value));
      }
    }
    assertEquals(name + " size", tuples, multimap.size());
    assertEquals(name + " keySet", oracle.keySet(), multimap.keySet());
    assertEquals(name + " iterated", tuples, count(multimap.entryIterator()));
    assertEquals(name + " containsKey null", oracle.containsKey(null), multimap.containsKey(null));
    multimap.toString();
    if (multimap instanceof SetMultimap.Immutable) {
      final SetMultimap.Immutable<Object, Object> copy =
          deserialize(serialize((SetMultimap.Immutable<Object, Object>) multimap));
      assertEquals(name + " read back", multimap, copy);
      assertEquals(name + " read back, hashCode", multimap.hashCode(), copy.hashCode());
    }
  }

  @Test
  public void multimapsAgreeWithAMapOfSets() throws Exception {
    int nullValueChecks = 0;
    int nullValueAmongOthers = 0;
    for (long seed = 0; seed < 40; seed++) {
      final Random random = new Random(seed);
      final java.util.Map<Object, java.util.Set<Object>> oracle = new HashMap<>();
      SetMultimap.Immutable<Object, Object> multimap = PersistentTrieSetMultimap.of();
      for (int step = 0; step < 300; step++) {
        final String name = "seed " + seed + ", step " + step;
        final int operation = random.nextInt(10);
        final Object key = random.nextInt(4) == 0 ? key(random) : (Object) random.nextInt(20);
        final Object value = random.nextInt(4) == 0 ? null : (Object) random.nextInt(4);
        if (operation < 5) {
          oracle.computeIfAbsent(key, k -> new HashSet<>()).add(value);
          multimap = multimap.__insert(key, value);
        } else if (operation < 7) {
          final java.util.Set<Object> values = oracle.get(key);
          if (values != null) {
            values.remove(value);
            if (values.isEmpty()) {
              oracle.remove(key);
            }
          }
          multimap = multimap.__remove(key, value);
        } else if (operation < 8) {
          oracle.put(key, new HashSet<>(Collections.singleton(value)));
          multimap = multimap.__put(key, value);
        } else {
          checkMultimap(name, oracle, multimap);
          for (java.util.Set<Object> values : oracle.values()) {
            if (values.contains(null)) {
              nullValueChecks++;
              if (values.size() > 1) {
                nullValueAmongOthers++;
              }
            }
          }
        }
      }
      checkMultimap("seed " + seed + ", end", oracle, multimap);
      final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
      for (java.util.Map.Entry<Object, java.util.Set<Object>> entry : oracle.entrySet()) {
        for (Object value : entry.getValue()) {
          builder.__insert(entry.getKey(), value);
        }
      }
      assertEquals("seed " + seed + ", transient", multimap, builder.freeze());
    }
    assertTrue("keys with a null value: " + nullValueChecks, nullValueChecks > 200);
    assertTrue("keys with a null value among others: " + nullValueAmongOthers,
        nullValueAmongOthers > 100);
  }

  @Test
  public void relationsKeepTheirInverseWithNullKeysAndValues() throws Exception {
    for (long seed = 0; seed < 30; seed++) {
      final Random random = new Random(seed);
      final java.util.Set<List<Object>> oracle = new HashSet<>();
      BinaryRelation.Immutable<Object, Object> relation = BinaryRelation.Immutable.of();
      for (int step = 0; step < 200; step++) {
        final Object key = random.nextInt(5) == 0 ? null : (Object) random.nextInt(10);
        final Object value = random.nextInt(5) == 0 ? null : (Object) random.nextInt(10);
        if (random.nextInt(3) > 0) {
          oracle.add(Arrays.asList(key, value));
          relation = (BinaryRelation.Immutable<Object, Object>) relation.__insert(key, value);
        } else {
          oracle.remove(Arrays.asList(key, value));
          relation = (BinaryRelation.Immutable<Object, Object>) relation.__remove(key, value);
        }
      }
      final String name = "seed " + seed;
      assertEquals(name + " size", oracle.size(), relation.size());
      assertEquals(name + " inverse size", oracle.size(), relation.inverse().size());
      for (List<Object> tuple : oracle) {
        assertTrue(name + " " + tuple, relation.containsEntry(tuple.get(0), tuple.get(1)));
        assertTrue(name + " inverse of " + tuple,
            relation.inverse().containsEntry(tuple.get(1), tuple.get(0)));
      }
      final BinaryRelation.Immutable<Object, Object> copy = deserialize(serialize(relation));
      assertEquals(name + " read back", relation, copy);
      assertEquals(name + " read back, inverse", relation.inverse(), copy.inverse());
    }
  }

  @Test
  public void specialisedFormsWithNullGrowAndShrink() throws Exception {
    for (int position = 0; position < 7; position++) {
      final java.util.Map<Object, Object> oracle = new HashMap<>();
      Map.Immutable<Object, Object> map = AbstractSpecialisedImmutableMap.mapOf();
      final java.util.Set<Object> setOracle = new HashSet<>();
      Set.Immutable<Object> set = AbstractSpecialisedImmutableSet.setOf();
      for (int i = 0; i < 8; i++) {
        final Object key = i == position ? null : (Object) i;
        final Object value = i % 3 == 0 ? null : (Object) ("v" + i);
        oracle.put(key, value);
        map = map.__put(key, value);
        setOracle.add(key);
        set = set.__insert(key);
        checkMap("put " + i + ", null at " + position, oracle, map);
        checkSet("insert " + i + ", null at " + position, setOracle, set);
      }
      for (int i = 0; i < 8; i++) {
        final Object key = i == position ? null : (Object) i;
        oracle.remove(key);
        map = map.__remove(key);
        setOracle.remove(key);
        set = set.__remove(key);
        checkMap("remove " + i + ", null at " + position, oracle, map);
        checkSet("remove " + i + ", null at " + position, setOracle, set);
      }
    }
  }

  @Test
  public void nullSharesACollisionNodeWithOtherKeysOfHashCodeZero() throws Exception {
    final List<Object> keys = new ArrayList<>();
    keys.add(null);
    keys.addAll(Arrays.asList(HASH_ZERO));
    final java.util.Map<Object, Object> oracle = new HashMap<>();
    Map.Immutable<Object, Object> map = PersistentTrieMap.of();
    final java.util.Set<Object> setOracle = new HashSet<>();
    Set.Immutable<Object> set = PersistentTrieSet.of();
    for (Object key : keys) {
      oracle.put(key, key == null ? "null" : null);
      map = map.__put(key, key == null ? "null" : null);
      setOracle.add(key);
      set = set.__insert(key);
    }
    checkMap("all keys of hash code 0", oracle, map);
    checkSet("all elements of hash code 0", setOracle, set);
    int collisionNodes = 0;
    for (Iterator<? extends PersistentTrieMap.AbstractMapNode<?, ?>> it =
        ((PersistentTrieMap<Object, Object>) map).nodeIterator(); it.hasNext(); ) {
      if (it.next() instanceof PersistentTrieMap.HashCollisionMapNode) {
        collisionNodes++;
      }
    }
    assertEquals("collision nodes of the map", 1, collisionNodes);
    assertEquals("collision nodes of the set", 1,
        setCollisionNodes((PersistentTrieSet<Object>) set));
    Set.Immutable<Object> receiver = set;
    Set.Immutable<Object> operand = PersistentTrieSet.of("", NOTHING, 0.0f);
    final java.util.Map<Object, Object> incomingOracle = new HashMap<>();
    Map.Immutable<Object, Object> incoming =
        PersistentTrieMap.of("", "incoming", NOTHING, "null", 0.0f, NOTHING);
    incomingOracle.put("", "incoming");
    incomingOracle.put(null, "null");
    incomingOracle.put(0.0f, null);
    Map.Immutable<Object, Object> receiverMap = map;
    for (int i = 0; i < 64; i++) {
      receiver = receiver.__insert(100 + i);
      operand = operand.__insert(132 + i);
      receiverMap = receiverMap.__put(100 + i, i);
      incoming = incoming.__put(132 + i, -i);
      incomingOracle.put(132 + i, -i);
    }
    final java.util.Set<Object> receiverOracle = new HashSet<>(receiver);
    final java.util.Set<Object> union = new HashSet<>(receiverOracle);
    union.addAll(operand);
    final Set.Immutable<Object> united = receiver.union(operand);
    checkSet("union", union, united);
    assertEquals("collision nodes of the union", 1,
        setCollisionNodes((PersistentTrieSet<Object>) united));
    checkSet("__insertAll", union, receiver.__insertAll(operand));
    final java.util.Set<Object> intersection = new HashSet<>(receiverOracle);
    intersection.retainAll(operand);
    final Set.Immutable<Object> intersected = receiver.intersect(operand);
    checkSet("intersection", intersection, intersected);
    checkSet("__retainAll", intersection, receiver.__retainAll(operand));
    assertEquals("collision nodes of the intersection", 1,
        setCollisionNodes((PersistentTrieSet<Object>) intersected));
    final java.util.Set<Object> difference = new HashSet<>(receiverOracle);
    difference.removeAll(operand);
    checkSet("__removeAll", difference, receiver.__removeAll(operand));
    final java.util.Map<Object, Object> putAll = new HashMap<>(receiverMap);
    putAll.putAll(incomingOracle);
    checkMap("__putAll", putAll, receiverMap.__putAll(incoming));
    final java.util.Map<Object, Object> mergeAll = new HashMap<>(receiverMap);
    incomingOracle.forEach((key, value) ->
        mergeAll.put(key, mergeAll.containsKey(key) ? "merged" : value));
    checkMap("__mergeAll", mergeAll, receiverMap.__mergeAll(incoming, (a, b) -> "merged"));
    final Set.Immutable<Object> receiverWithoutNull = receiver.__remove(NOTHING);
    checkSet("union, null only in the operand", union, receiverWithoutNull.union(operand));
    final java.util.Set<Object> operandOnly = new HashSet<>(operand);
    operandOnly.removeAll(receiverWithoutNull);
    checkSet("__removeAll of a set without null", operandOnly,
        operand.__removeAll(receiverWithoutNull));
    final Map.Immutable<Object, Object> receiverMapWithoutNull = receiverMap.__remove(NOTHING);
    checkMap("__putAll, null only in the incoming map", putAll,
        receiverMapWithoutNull.__putAll(incoming));
    final java.util.Map<Object, Object> mergeAllWithoutNull = new HashMap<>(receiverMapWithoutNull);
    incomingOracle.forEach((key, value) -> mergeAllWithoutNull.put(key,
        mergeAllWithoutNull.containsKey(key) ? "merged" : value));
    checkMap("__mergeAll, null only in the incoming map", mergeAllWithoutNull,
        receiverMapWithoutNull.__mergeAll(incoming, (a, b) -> "merged"));
    for (Object key : keys) {
      oracle.remove(key);
      map = map.__remove(key);
      setOracle.remove(key);
      set = set.__remove(key);
      checkMap("removed " + key, oracle, map);
      checkSet("removed " + key, setOracle, set);
    }
    assertTrue("empty after removing every key", map.isEmpty());
    assertTrue("empty after removing every element", set.isEmpty());
  }

  private static int setCollisionNodes(PersistentTrieSet<Object> set) {
    int count = 0;
    for (Iterator<? extends PersistentTrieSet.AbstractSetNode<?>> it = set.nodeIterator();
        it.hasNext(); ) {
      if (it.next().getClass().getSimpleName().equals("HashCollisionSetNode")) {
        count++;
      }
    }
    return count;
  }

  @Test
  public void setAlgebraWithNullKeepsTheMembersOfTheBaseOperand() throws Exception {
    Set.Immutable<Object> large = PersistentTrieSet.of(NOTHING);
    Set.Immutable<Object> largeWithoutNull = PersistentTrieSet.of();
    Set.Immutable<Object> subset = PersistentTrieSet.of(NOTHING);
    Set.Immutable<Object> subsetWithoutNull = PersistentTrieSet.of();
    Set.Immutable<Object> copies = PersistentTrieSet.of(NOTHING);
    Set.Immutable<Object> disjoint = PersistentTrieSet.of();
    for (int i = 0; i < 200; i++) {
      final String member = "m" + i;
      large = large.__insert(member);
      largeWithoutNull = largeWithoutNull.__insert(member);
      if (i < 150) {
        subset = subset.__insert(member);
        subsetWithoutNull = subsetWithoutNull.__insert(member);
        copies = copies.__insert(new String(member));
      }
      if (i < 160) {
        disjoint = disjoint.__insert("d" + i);
      }
    }

    assertSame("union with a subset", large, large.union(subset));
    assertSame("intersection with a superset", subset, subset.intersect(large));
    assertSame("subtraction of a disjoint set", large, large.subtract(disjoint));
    assertSame("empty result", PersistentTrieSet.of(),
        PersistentTrieSet.of(NOTHING).subtract(PersistentTrieSet.of(NOTHING, 1)));

    final Set.Immutable<Object> inserted = copies.__insertAll(large);
    checkSet("__insertAll", new HashSet<>(large), inserted);
    for (Object member : copies) {
      assertSame("__insertAll keeps the member of this set " + member, member,
          inserted.get(member));
    }
    final Set.Immutable<Object> retained = copies.__retainAll(large);
    assertSame("__retainAll", copies, retained);
    checkSet("__retainAll", new HashSet<>(copies), retained);
    for (Object member : retained) {
      assertSame("__retainAll keeps the member of this set " + member, copies.get(member),
          member);
    }

    final java.util.Set<Object> union = new HashSet<>(largeWithoutNull);
    union.add(null);
    checkSet("union, null only in the smaller operand", union, largeWithoutNull.union(subset));
    checkSet("intersection, null only in the smaller operand", new HashSet<>(subsetWithoutNull),
        largeWithoutNull.intersect(subset));
    final java.util.Set<Object> rest = new HashSet<>(largeWithoutNull);
    rest.removeAll(subsetWithoutNull);
    checkSet("subtraction of a set with null", rest, large.subtract(subset));
    rest.add(null);
    checkSet("subtraction of a set without null", rest, large.subtract(subsetWithoutNull));
  }

  @Test
  public void lookupsTellANullValueFromAMissingKey() {
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(1, NOTHING);
    assertNull(map.get(1));
    assertTrue(map.containsKey(1));
    assertNull(map.get(2));
    assertFalse(map.containsKey(2));
    assertEquals("default", map.getOrDefault(2, "default"));
    assertNull(map.getOrDefault(1, "default"));
    final Map.Transient<Object, Object> builder = map.asTransient();
    assertNull(builder.__put(1, "one"));
    assertEquals("one", builder.__remove(1));
    assertFalse(builder.containsKey(1));
    final Set.Immutable<Object> set = PersistentTrieSet.of(NOTHING, 1);
    assertNull(set.get(NOTHING));
    assertTrue(set.contains(NOTHING));
    assertEquals(1, set.get(1));
  }

  @Test
  public void transientIteratorsRemoveOnlyTheElementThatNextReturned() {
    final Set.Transient<Object> set = PersistentTrieSet.transientOf();
    set.__insert(NOTHING);
    set.__insert(1);
    final Iterator<Object> elements = set.keyIterator();
    assertThrows("set, before next", IllegalStateException.class, elements::remove);
    assertEquals("set size", 2, set.size());
    final Object element = elements.next();
    elements.remove();
    assertFalse("set, removed element", set.contains(element));
    assertEquals("set size after remove", 1, set.size());
    assertThrows("set, second remove", IllegalStateException.class, elements::remove);

    final Map.Transient<Object, Object> map = PersistentTrieMap.transientOf();
    map.__put(NOTHING, 1);
    map.__put(1, NOTHING);
    final Iterator<Object> keys = map.keyIterator();
    assertThrows("map, before next", IllegalStateException.class, keys::remove);
    assertEquals("map size", 2, map.size());
    final Object key = keys.next();
    keys.remove();
    assertFalse("map, removed key", map.containsKey(key));
    assertEquals("map size after remove", 1, map.size());
    assertThrows("map, second remove", IllegalStateException.class, keys::remove);

    final SetMultimap.Transient<Object, Object> multimap = PersistentTrieSetMultimap.transientOf();
    multimap.__insert(NOTHING, NOTHING);
    multimap.__insert(1, "a");
    final Iterator<java.util.Map.Entry<Object, Object>> entries = multimap.entryIterator();
    assertThrows("multimap, before next", IllegalStateException.class, entries::remove);
    assertEquals("multimap size", 2, multimap.size());
    final java.util.Map.Entry<Object, Object> entry = entries.next();
    assertTrue("multimap, second entry", entries.hasNext());
    entries.remove();
    assertFalse("multimap, removed entry",
        multimap.containsEntry(entry.getKey(), entry.getValue()));
    assertEquals("multimap size after remove", 1, multimap.size());
    assertThrows("multimap, second remove", IllegalStateException.class, entries::remove);
    final java.util.Map.Entry<Object, Object> rest = entries.next();
    assertTrue("multimap, entry after remove",
        multimap.containsEntry(rest.getKey(), rest.getValue()));
    assertFalse("multimap, no third entry", entries.hasNext());
  }

  @Test
  public void aMissingSetOfKeysOrValuesIsRejectedWithItsName() {
    final Set.Immutable<Object> noSet = null;
    final SetMultimap.Immutable<Object, Object> multimap = PersistentTrieSetMultimap.of();
    assertRejected("multimap __insert(K, Set)", "values", () -> multimap.__insert("k", noSet));
    assertRejected("multimap __put(K, Set)", "values", () -> multimap.__put("k", noSet));
    assertRejected("multimap __insert(Set, V)", "keys", () -> multimap.__insert(noSet, "v"));
    final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
    assertRejected("transient __insert(K, Set)", "values", () -> builder.__insert("k", noSet));
    assertRejected("transient __put(K, Set)", "values", () -> builder.__put("k", noSet));
    final BinaryRelation.Immutable<Object, Object> relation = BinaryRelation.Immutable.of();
    assertRejected("relation __insert(K, Set)", "values", () -> relation.__insert("k", noSet));
    final BinaryRelation.Transient<Object, Object> relationBuilder = BinaryRelation.Transient.of();
    assertRejected("relation transient __insert(K, Set)", "values",
        () -> relationBuilder.__insert("k", noSet));
    assertRejected("relation transient __put(K, Set)", "values",
        () -> relationBuilder.__put("k", noSet));
    assertTrue("a null value", multimap.__insert("k", NOTHING).containsEntry("k", NOTHING));
  }

  private static void assertRejected(String call, String name, ThrowingRunnable action) {
    assertEquals(call, name, assertThrows(call, NullPointerException.class, action).getMessage());
  }

  @Test
  public void findFirstThrowsForANullFirstElement() {
    final Set.Immutable<Object> set = PersistentTrieSet.of(NOTHING);
    assertThrows(NullPointerException.class, set::findFirst);
    assertEquals("a", PersistentTrieSet.of("a").findFirst().get());
  }
}
