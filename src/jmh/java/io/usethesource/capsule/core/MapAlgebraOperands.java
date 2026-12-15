/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.generators.CollidableInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Pairs of a receiver and an incoming map for the map algebra benchmarks. Unless its shape states
 * otherwise, the receiver holds {@code size} entries. The keys have scrambled hash codes, so that
 * the tries have the irregular shapes of maps of hashed objects. The constructor checks how many
 * trie nodes the two maps share. At size 16, {@code FEW_INCOMING} and {@code SOME_INCOMING} have
 * the same incoming map.
 */
public final class MapAlgebraOperands {

  public enum Shape {
    /** The incoming map derives from the receiver by one value replacement. */
    SHARED_ONE,
    /** The incoming map derives from the receiver by {@code min(size / 4, 64)} replacements. */
    SHARED_SPREAD,
    /** The incoming map replaces every value, and shares the key objects but no node. */
    SHARED_ALL,
    /** The entries of {@code SHARED_ONE}, rebuilt so that the maps share no node. */
    REBUILT_ONE,
    /** Every other entry of the receiver, rebuilt with one value replaced. */
    REBUILT_HALF,
    /** {@code SHARED_ONE}, and a receiver key that shares two partitions with the edited key. */
    LEFT_NESTED,
    /** New values for equal but distinct key objects. */
    EQUAL_KEYS,
    /** Incoming keys in other root slots, so that the root bitmaps alone show no common key. */
    DISJOINT,
    /** Independent maps without common keys whose root slots overlap. */
    NO_COMMON_KEYS,
    /** Independent maps whose keys overlap by half. */
    HALF,
    /** An incoming map of two entries, one of them new. */
    TINY_INCOMING,
    /**
     * An independent incoming map of eight entries, half of them new. At size 4096, it is below
     * the bound for puts entry by entry.
     */
    FEW_INCOMING,
    /**
     * An independent incoming map of {@code max(8, size / 16)} entries, half of them new. At size
     * 4096, it is above the bound for puts entry by entry.
     */
    SOME_INCOMING,
    /** A receiver of two entries. */
    TINY_RECEIVER,
    /** Up to 256 keys with the same hash code, and a shared collision node. */
    COLLISION_SHARED,
    /** Like {@code COLLISION_SHARED}, but rebuilt in the same order without shared nodes. */
    COLLISION_REBUILT,
    /** Like {@code COLLISION_REBUILT}, but in reverse order. */
    COLLISION_REVERSED,
    /** Up to 2048 keys with the same hash code. The last of them gets a new value. */
    COLLISION_EDIT,
    /** Like {@code COLLISION_EDIT}, but with the incoming map rebuilt in the same order. */
    COLLISION_EDIT_REBUILT,
    /** Like {@code COLLISION_EDIT_REBUILT}, but in reverse order. */
    COLLISION_EDIT_REVERSED
  }

  // The one key of the collision shapes outside their collision node.
  private static final CollidableInteger OUTSIDE = new CollidableInteger(-1, 1);

  final Map.Immutable<Object, Integer> receiver;
  final Map.Immutable<Object, Integer> incoming;

  MapAlgebraOperands(final Shape shape, final int size) {
    // Below 12 entries, the replacements of SHARED_SPREAD reach every node.
    if (size < 12) {
      throw new IllegalArgumentException("size must be at least 12");
    }

    final CollidableInteger[] keys = keys(0, size);
    final Map.Immutable<Object, Integer> base = entries(keys, 0);
    // Reversing the entries makes the search quadratic. Allow larger nodes for edits inside the
    // collision node, where the cost of checking for reuse depends on the order of the entries.
    final int buckets = Math.min(size, 256);

    switch (shape) {
      case SHARED_ONE:
        receiver = base;
        incoming = replaceValues(base, keys, 1);
        break;
      case SHARED_SPREAD:
        receiver = base;
        // A quarter of the entries, but at most 64, so that the incoming map still shares most
        // nodes.
        incoming = replaceValues(base, keys, Math.min(size / 4, 64));
        break;
      case SHARED_ALL:
        receiver = base;
        incoming = replaceValues(base, keys, size);
        break;
      case REBUILT_ONE:
        receiver = base;
        incoming = rebuild(replaceValues(base, keys, 1), false);
        break;
      case REBUILT_HALF:
        receiver = base;
        incoming = rebuiltHalf(base, keys);
        break;
      case LEFT_NESTED:
        receiver = base.__put(nestedKey(keys[0]), -1);
        incoming = replaceValues(base, keys, 1);
        break;
      case EQUAL_KEYS:
        receiver = base;
        incoming = entries(copiesOf(keys), 1);
        break;
      case DISJOINT:
        receiver = base;
        incoming = entries(keysInOtherSlots(keys), 0);
        break;
      case NO_COMMON_KEYS:
        receiver = base;
        incoming = entries(keys(size, size), 1);
        break;
      case HALF:
        receiver = base;
        incoming = entries(keys(size / 2, size), 1);
        break;
      case TINY_INCOMING:
        receiver = base;
        incoming = PersistentTrieMap.of(keys[0], -1, key(size), -2);
        break;
      case FEW_INCOMING:
        receiver = base;
        incoming = sample(keys, 8);
        break;
      case SOME_INCOMING:
        receiver = base;
        incoming = sample(keys, Math.max(8, size / 16));
        break;
      case TINY_RECEIVER:
        receiver = PersistentTrieMap.of(keys[0], -1, key(size), -2);
        incoming = base;
        break;
      case COLLISION_SHARED:
        receiver = collisions(buckets);
        incoming = receiver.__put(OUTSIDE, 8);
        break;
      case COLLISION_REBUILT:
        receiver = collisions(buckets);
        incoming = rebuild(receiver.__put(OUTSIDE, 8), false);
        break;
      case COLLISION_REVERSED:
        receiver = collisions(buckets);
        incoming = rebuild(receiver.__put(OUTSIDE, 8), true);
        break;
      case COLLISION_EDIT:
      case COLLISION_EDIT_REBUILT:
      case COLLISION_EDIT_REVERSED:
        final int count = Math.min(size, 2048);
        receiver = collisions(count);
        final Map.Immutable<Object, Integer> edited =
            receiver.__put(new CollidableInteger(count - 1, 0), -1);
        incoming =
            shape == Shape.COLLISION_EDIT
                ? edited
                : rebuild(edited, shape == Shape.COLLISION_EDIT_REVERSED);
        break;
      default:
        throw new IllegalArgumentException(shape.toString());
    }

    checkSharing(shape, size);
  }

  // Keys with even hash codes. Scrambling spreads the hash codes like those of hashed objects, and
  // doubling makes them even, so that a key with an odd hash code lands in a root slot that none
  // of these keys occupies.
  private static CollidableInteger key(final int index) {
    return new CollidableInteger(index, scramble(index) << 1);
  }

  // The finalizer of MurmurHash3: a bijection on int that makes every bit of the result depend on
  // every bit of the argument.
  private static int scramble(final int value) {
    int x = value;
    x ^= x >>> 16;
    x *= 0x85ebca6b;
    x ^= x >>> 13;
    x *= 0xc2b2ae35;
    return x ^ (x >>> 16);
  }

  private static CollidableInteger[] keys(final int from, final int count) {
    final CollidableInteger[] keys = new CollidableInteger[count];
    for (int i = 0; i < count; i++) {
      keys[i] = key(from + i);
    }
    return keys;
  }

  // A new key whose hash code differs from that of the given key only in bit 10, so that both
  // keys share the first two 5-bit partitions and split in the third. No other key has the value
  // Integer.MIN_VALUE.
  private static CollidableInteger nestedKey(final CollidableInteger key) {
    return new CollidableInteger(Integer.MIN_VALUE, key.hashCode() ^ (1 << 10));
  }

  // New keys whose hash codes are odd, unlike those of the receiver's keys. Negative values keep
  // them unequal to the receiver's keys.
  private static CollidableInteger[] keysInOtherSlots(final CollidableInteger[] keys) {
    final CollidableInteger[] others = new CollidableInteger[keys.length];
    for (int i = 0; i < keys.length; i++) {
      others[i] = new CollidableInteger(-1 - keys[i].value(), keys[i].hashCode() + 1);
    }
    return others;
  }

  private static CollidableInteger copyOf(final CollidableInteger key) {
    return new CollidableInteger(key.value(), key.hashCode());
  }

  private static CollidableInteger[] copiesOf(final CollidableInteger[] keys) {
    final CollidableInteger[] copies = new CollidableInteger[keys.length];
    for (int i = 0; i < keys.length; i++) {
      copies[i] = copyOf(keys[i]);
    }
    return copies;
  }

  private static Map.Immutable<Object, Integer> entries(
      final CollidableInteger[] keys, final int valueOffset) {
    Map.Immutable<Object, Integer> map = PersistentTrieMap.of();
    for (int i = 0; i < keys.length; i++) {
      map = map.__put(keys[i], i + valueOffset);
    }
    return map;
  }

  // The first count keys get new values.
  private static Map.Immutable<Object, Integer> replaceValues(
      final Map.Immutable<Object, Integer> base, final CollidableInteger[] keys, final int count) {
    Map.Immutable<Object, Integer> map = base;
    for (int i = 0; i < count; i++) {
      map = map.__put(keys[i], -map.get(keys[i]) - 1);
    }
    return map;
  }

  // Copies of count / 2 receiver keys and count / 2 new keys, all with new values.
  private static Map.Immutable<Object, Integer> sample(
      final CollidableInteger[] keys, final int count) {
    Map.Immutable<Object, Integer> map = PersistentTrieMap.of();
    for (int i = 0; i < count / 2; i++) {
      map = map.__put(copyOf(keys[i]), -i - 1);
      map = map.__put(key(keys.length + i), i);
    }
    return map;
  }

  // Every other key with its value object, and the first of them with a new value.
  private static Map.Immutable<Object, Integer> rebuiltHalf(
      final Map.Immutable<Object, Integer> base, final CollidableInteger[] keys) {
    Map.Immutable<Object, Integer> half = PersistentTrieMap.of();
    for (int i = 0; i < keys.length; i += 2) {
      half = half.__put(keys[i], base.get(keys[i]));
    }
    return half.__put(keys[0], -1);
  }

  // Keeps the key and value objects, but no node.
  private static Map.Immutable<Object, Integer> rebuild(
      final Map.Immutable<Object, Integer> map, final boolean reversed) {
    final List<java.util.Map.Entry<Object, Integer>> entries = new ArrayList<>(map.entrySet());
    if (reversed) {
      Collections.reverse(entries);
    }
    Map.Immutable<Object, Integer> copy = PersistentTrieMap.of();
    for (java.util.Map.Entry<Object, Integer> entry : entries) {
      copy = copy.__put(entry.getKey(), entry.getValue());
    }
    return copy;
  }

  private static Map.Immutable<Object, Integer> collisions(final int count) {
    Map.Immutable<Object, Integer> map = PersistentTrieMap.of();
    for (int i = 0; i < count; i++) {
      map = map.__put(new CollidableInteger(i, 0), count + i);
    }
    return map.__put(OUTSIDE, 7);
  }

  private void checkSharing(final Shape shape, final int size) {
    final java.util.Set<Object> receiverNodes = nodes(receiver);
    final int total = receiverNodes.size();
    receiverNodes.retainAll(nodes(incoming));
    final int shared = receiverNodes.size();

    final boolean expected;
    switch (shape) {
      case SHARED_ONE:
      case SHARED_SPREAD:
      case LEFT_NESTED:
      case COLLISION_SHARED:
        // An edit copies the nodes on its paths and keeps all others.
        expected = shared > 0 && shared < total;
        break;
      default:
        expected = shared == 0;
    }
    if (!expected) {
      throw new IllegalStateException(shape + ": " + shared + " of " + total + " nodes shared");
    }
  }

  private static java.util.Set<Object> nodes(final Map.Immutable<Object, Integer> map) {
    final java.util.Set<Object> identities = Collections.newSetFromMap(new IdentityHashMap<>());
    collect(((PersistentTrieMap<Object, Integer>) map).getRootNode(), identities);
    return identities;
  }

  private static void collect(
      final PersistentTrieMap.AbstractMapNode<Object, Integer> node,
      final java.util.Set<Object> identities) {
    if (identities.add(node)) {
      for (int i = 0; i < node.nodeArity(); i++) {
        collect(node.getNode(i), identities);
      }
    }
  }
}
