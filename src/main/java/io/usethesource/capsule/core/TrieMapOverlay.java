/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentTrieMap.CompactMapNode.BIT_PARTITION_SIZE;
import static io.usethesource.capsule.core.PersistentTrieMap.CompactMapNode.HASH_CODE_LENGTH;
import static io.usethesource.capsule.core.PersistentTrieMap.CompactMapNode.bitpos;
import static io.usethesource.capsule.core.PersistentTrieMap.CompactMapNode.mask;
import static io.usethesource.capsule.core.PersistentTrieMap.CompactMapNode.mergeTwoKeyValPairs;
import static io.usethesource.capsule.core.PersistentTrieMap.CompactMapNode.nodeOf;

import io.usethesource.capsule.core.PersistentTrieMap.BitmapIndexedMapNode;
import io.usethesource.capsule.core.PersistentTrieMap.CompactMapNode;
import io.usethesource.capsule.core.PersistentTrieMap.HashCollisionMapNode;
import io.usethesource.capsule.core.trie.MapNodeResult;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

/**
 * Computes the union of the mappings of two {@link PersistentTrieMap}s by a lockstep traversal of
 * their bitmaps. For a key that both maps contain, the result keeps the key object of the receiver
 * and takes the incoming value, or the value that a resolver returns. The traversal keeps a
 * subtree that only one map holds as a whole. Without a resolver, it also keeps a subtree that
 * both maps share as a whole. A resolver sees every common key, also in shared subtrees.
 *
 * <p>The traversal computes these numbers for the result:
 * <ul>
 *   <li>the size;
 *   <li>the hash code sum of the entries whose values have stable hash codes;
 *   <li>the count of the other values.
 * </ul>
 * It starts from the numbers of one operand. It changes them only for a key that this operand
 * lacks, or for a key that maps to another value object in the result. The traversal calls {@code hashCode} on a value only if that value has a stable hash code. A
 * {@link PersistentRelaxedVector} value is the exception. If nothing called {@code hashCode} on
 * that vector before, the traversal calls it, to decide whether the vector has a stable hash code.
 *
 * <p>A {@code BitmapIndexedMapNode} stores its entries as key-value pairs from the start of its
 * array, and its children from the end in reverse order.
 */
final class TrieMapOverlay<K, V> {

  // Without a resolver, the incoming value replaces the value of the receiver.
  private final BiFunction<? super V, ? super V, ? extends V> resolver;
  private final boolean receiverValuesHaveStableHashCodes;
  private final boolean incomingValuesHaveStableHashCodes;
  private final boolean fromIncoming;
  private int sizeDelta;
  private int hashDelta;
  private int unstableValueDelta;
  // A replacement can leave every delta at zero, for example with a value of the same hash code.
  private boolean replaced;
  private boolean addedKey;
  private Class<?> lastStableValueClass;

  private TrieMapOverlay(
      final BiFunction<? super V, ? super V, ? extends V> resolver,
      final boolean receiverValuesHaveStableHashCodes,
      final boolean incomingValuesHaveStableHashCodes,
      final boolean fromIncoming) {
    this.resolver = resolver;
    this.receiverValuesHaveStableHashCodes = receiverValuesHaveStableHashCodes;
    this.incomingValuesHaveStableHashCodes = incomingValuesHaveStableHashCodes;
    this.fromIncoming = fromIncoming;
  }

  /**
   * Returns a trie with the mappings of both maps, with the incoming value object for each common
   * key. Returns {@code receiver} if {@code incoming} adds no key and replaces no value object, and
   * can return {@code incoming} if the result equals it.
   */
  static <K, V> PersistentTrieMap<K, V> putAll(
      final PersistentTrieMap<K, V> receiver, final PersistentTrieMap<K, V> incoming) {
    if (receiver == incoming) {
      return receiver;
    }
    return combine(receiver, incoming, null);
  }

  /**
   * Returns the union of the mappings, with the value of a common key that {@code resolver}
   * computes from the value of the receiver and the incoming value.
   */
  static <K, V> PersistentTrieMap<K, V> mergeAll(
      final PersistentTrieMap<K, V> receiver,
      final PersistentTrieMap<K, V> incoming,
      final BiFunction<? super V, ? super V, ? extends V> resolver) {
    return combine(receiver, incoming, Objects.requireNonNull(resolver, "resolver"));
  }

  private static <K, V> PersistentTrieMap<K, V> combine(
      final PersistentTrieMap<K, V> receiver,
      final PersistentTrieMap<K, V> incoming,
      final BiFunction<? super V, ? super V, ? extends V> resolver) {
    if (incoming.isEmpty()) {
      return receiver;
    }
    if (receiver.isEmpty()) {
      return incoming;
    }

    final CompactMapNode<K, V> left = (CompactMapNode<K, V>) receiver.getRootNode();
    final CompactMapNode<K, V> right = (CompactMapNode<K, V>) incoming.getRootNode();

    // Roots in disjoint slots share no key, so the sizes, hash code sums and unstable value counts
    // of both maps add up.
    if (((left.nodeMap() | left.dataMap()) & (right.nodeMap() | right.dataMap())) == 0) {
      return new PersistentTrieMap<>(
          joinDisjointRoots(left, right),
          receiver.stableEntriesHashCode() + incoming.stableEntriesHashCode(),
          receiver.size() + incoming.size(),
          receiver.unstableValueCount() + incoming.unstableValueCount());
    }

    // A put touches one slot per level, while the traversal visits every slot of the nodes that it
    // enters. Puts entry by entry cost less for an incoming map below 1/32 of the receiver's size.
    if (incoming.size() < receiver.size() / 32) {
      return combineEntryByEntry(receiver, incoming, resolver);
    }

    // Starting from the numbers of the incoming map, the traversal counts at most
    // receiver.size() + c values for c common keys. Starting from those of the receiver, it
    // counts at least incoming.size() - c values. Without a resolver, the first bound is
    // receiver.size() - c.
    final boolean fromIncoming =
        resolver == null
            ? receiver.size() <= incoming.size()
            : 3L * receiver.size() <= incoming.size();
    final TrieMapOverlay<K, V> overlay =
        new TrieMapOverlay<>(
            resolver, receiver.hasCachedHashCode(), incoming.hasCachedHashCode(), fromIncoming);
    final CompactMapNode<K, V> root = overlay.merge(left, right, 0);

    if (!overlay.addedKey && !overlay.replaced) {
      return receiver;
    }
    if (root == right) {
      return incoming;
    }
    final PersistentTrieMap<K, V> start = fromIncoming ? incoming : receiver;
    return new PersistentTrieMap<>(
        root,
        start.stableEntriesHashCode() + overlay.hashDelta,
        start.size() + overlay.sizeDelta,
        start.unstableValueCount() + overlay.unstableValueDelta);
  }

  private static <K, V> PersistentTrieMap<K, V> combineEntryByEntry(
      final PersistentTrieMap<K, V> receiver,
      final PersistentTrieMap<K, V> incoming,
      final BiFunction<? super V, ? super V, ? extends V> resolver) {
    final PersistentTrieMap.TransientTrieMap<K, V> editor =
        (PersistentTrieMap.TransientTrieMap<K, V>) receiver.asTransient();
    if (resolver == null) {
      return editor.__putAll(incoming) ? (PersistentTrieMap<K, V>) editor.freeze() : receiver;
    }

    boolean modified = false;
    for (Iterator<Map.Entry<K, V>> it = incoming.entryIterator(); it.hasNext(); ) {
      final Map.Entry<K, V> entry = it.next();
      final Object existing = editor.findValue(entry.getKey());
      final V value =
          existing == PersistentTrieMap.NOT_FOUND
              ? entry.getValue()
              : resolver.apply((V) existing, entry.getValue());
      final int sizeBefore = editor.size();
      final V replaced = editor.__put(entry.getKey(), value);
      modified |= editor.size() != sizeBefore || replaced != value;
    }
    return modified ? (PersistentTrieMap<K, V>) editor.freeze() : receiver;
  }

  private static <K, V> CompactMapNode<K, V> joinDisjointRoots(
      final CompactMapNode<K, V> left, final CompactMapNode<K, V> right) {
    final int dataMap = left.dataMap() | right.dataMap();
    final int nodeMap = left.nodeMap() | right.nodeMap();
    final Object[] slots = new Object[2 * Integer.bitCount(dataMap) + Integer.bitCount(nodeMap)];

    int cursor = 0;
    for (int bits = dataMap; bits != 0; bits &= bits - 1) {
      final int bit = Integer.lowestOneBit(bits);
      final CompactMapNode<K, V> source = (left.dataMap() & bit) != 0 ? left : right;
      final int index = source.dataIndex(bit);
      slots[cursor++] = source.getKey(index);
      slots[cursor++] = source.getValue(index);
    }

    cursor = slots.length;
    for (int bits = nodeMap; bits != 0; bits &= bits - 1) {
      final int bit = Integer.lowestOneBit(bits);
      slots[--cursor] = ((left.nodeMap() & bit) != 0 ? left : right).nodeAt(bit);
    }

    return nodeOf(null, nodeMap, dataMap, slots);
  }

  private void add(final K key, final V value) {
    addedKey = true;
    if (!fromIncoming) {
      count(key, value, incomingValuesHaveStableHashCodes);
    }
  }

  private void keep(final K key, final V value) {
    if (fromIncoming) {
      count(key, value, receiverValuesHaveStableHashCodes);
    }
  }

  private void count(final K key, final V value, final boolean stable) {
    sizeDelta++;
    if (stable || hasStableHashCode(value)) {
      hashDelta += hashOf(key) ^ (value == null ? 0 : value.hashCode());
    } else {
      unstableValueDelta++;
    }
  }

  private boolean hasStableHashCode(final Object value) {
    if (value == null) {
      return true;
    }
    final Class<?> type = value.getClass();
    if (type == lastStableValueClass) {
      return true;
    }
    if (!PersistentTrieMap.hasStableHashCode(value, type)) {
      return false;
    }
    if (!StableHashCodes.isDecidedPerInstance(type)) {
      lastStableValueClass = type;
    }
    return true;
  }

  private void addSubtree(final CompactMapNode<K, V> node) {
    addedKey = true;
    if (!fromIncoming) {
      countSubtree(node, incomingValuesHaveStableHashCodes);
    }
  }

  private void keepSubtree(final CompactMapNode<K, V> node) {
    if (fromIncoming) {
      countSubtree(node, receiverValuesHaveStableHashCodes);
    }
  }

  private void countSubtree(final CompactMapNode<K, V> node, final boolean stable) {
    for (int i = 0; i < node.payloadArity(); i++) {
      count(node.getKey(i), node.getValue(i), stable);
    }
    for (int i = 0; i < node.nodeArity(); i++) {
      countSubtree(node.getNode(i), stable);
    }
  }

  private void replace(final K key, final V previous, final V incoming, final V next) {
    if (previous != next) {
      replaced = true;
    }
    if (!fromIncoming) {
      if (previous != next) {
        account(key, previous, receiverValuesHaveStableHashCodes, next);
      }
    } else if (incoming != next) {
      account(key, incoming, incomingValuesHaveStableHashCodes, next);
    }
  }

  private void account(
      final K key, final V previous, final boolean previousStable, final V next) {
    final int keyHash = hashOf(key);
    if (previousStable || hasStableHashCode(previous)) {
      hashDelta -= keyHash ^ (previous == null ? 0 : previous.hashCode());
    } else {
      unstableValueDelta--;
    }
    if ((resolver == null && incomingValuesHaveStableHashCodes) || hasStableHashCode(next)) {
      hashDelta += keyHash ^ (next == null ? 0 : next.hashCode());
    } else {
      unstableValueDelta++;
    }
  }

  private V resolve(final K key, final V existing, final V incoming) {
    final V value =
        resolver == null
            ? incoming
            : resolver.apply(existing, incoming);
    replace(key, existing, incoming, value);
    return value;
  }

  private CompactMapNode<K, V> merge(
      final CompactMapNode<K, V> left, final CompactMapNode<K, V> right, final int shift) {
    if (left == right && resolver == null) {
      return left;
    }
    if (shift >= HASH_CODE_LENGTH) {
      return mergeCollisions(left, right);
    }
    if (left == right || haveSameBitmapsAndInlineKeys(left, right)) {
      return resolver == null
          ? overlayAligned(left, right, shift)
          : resolveAligned(left, right, shift);
    }
    return mergeSlots(left, right, shift);
  }

  private static <K, V> boolean haveSameBitmapsAndInlineKeys(
      final CompactMapNode<K, V> left, final CompactMapNode<K, V> right) {
    if (left.dataMap() != right.dataMap() || left.nodeMap() != right.nodeMap()) {
      return false;
    }
    for (int i = 0; i < left.payloadArity(); i++) {
      if (left.getKey(i) != right.getKey(i)) {
        return false;
      }
    }
    return true;
  }

  // Both nodes have the same bitmaps and inline key objects, so the result is the incoming node
  // with merged children.
  private CompactMapNode<K, V> overlayAligned(
      final CompactMapNode<K, V> left, final CompactMapNode<K, V> right, final int shift) {
    for (int i = 0; i < left.payloadArity(); i++) {
      replace(left.getKey(i), left.getValue(i), right.getValue(i), right.getValue(i));
    }

    final Object[] incoming = ((BitmapIndexedMapNode<K, V>) right).nodes;
    Object[] result = null;
    for (int i = 0; i < left.nodeArity(); i++) {
      final CompactMapNode<K, V> child =
          merge(left.getNode(i), right.getNode(i), shift + BIT_PARTITION_SIZE);
      if (child != right.getNode(i)) {
        if (result == null) {
          result = incoming.clone();
        }
        result[incoming.length - 1 - i] = child;
      }
    }

    // The merged slots can equal those of both operands. Returning the receiver's node then lets
    // the parent return the receiver's node as well.
    final Object[] slots = result == null ? incoming : result;
    if (holdsSlots(left, right.nodeMap(), right.dataMap(), slots)) {
      return left;
    }
    return result == null ? right : nodeOf(null, right.nodeMap(), right.dataMap(), result);
  }

  // Both nodes have the same bitmaps and inline key objects, and the resolver sees every common
  // key. The result stays the slot array of an operand while that array holds every slot so far,
  // and becomes a copy once neither does.
  private CompactMapNode<K, V> resolveAligned(
      final CompactMapNode<K, V> left, final CompactMapNode<K, V> right, final int shift) {
    final Object[] original = ((BitmapIndexedMapNode<K, V>) left).nodes;
    final Object[] incoming = ((BitmapIndexedMapNode<K, V>) right).nodes;
    final int dataEnd = 2 * left.payloadArity();

    Object[] result = original;
    boolean matchesIncoming = true;

    for (int slot = 0; slot < original.length; slot++) {
      final Object value;
      if (slot >= dataEnd) {
        final int index = original.length - 1 - slot;
        value = merge(left.getNode(index), right.getNode(index), shift + BIT_PARTITION_SIZE);
      } else if (slot % 2 == 1) {
        final int index = slot / 2;
        value = resolve(left.getKey(index), left.getValue(index), right.getValue(index));
      } else {
        // Both arrays hold the same key object in this slot.
        value = original[slot];
      }

      matchesIncoming &= value == incoming[slot];
      if (result[slot] != value) {
        if (matchesIncoming) {
          result = incoming;
        } else {
          if (result == original || result == incoming) {
            result = result.clone();
          }
          result[slot] = value;
        }
      }
    }

    if (result == original) {
      return left;
    }
    if (result == incoming) {
      return right;
    }
    return nodeOf(null, left.nodeMap(), left.dataMap(), result);
  }

  private CompactMapNode<K, V> mergeSlots(
      final CompactMapNode<K, V> left, final CompactMapNode<K, V> right, final int shift) {
    int nodeMap = left.nodeMap() | right.nodeMap();
    int dataMap = (left.dataMap() | right.dataMap()) & ~nodeMap;

    // Two different keys in the same slot move to a new child.
    for (int bits = left.dataMap() & right.dataMap(); bits != 0; bits &= bits - 1) {
      final int bit = Integer.lowestOneBit(bits);
      if (!Objects.equals(left.getKey(left.dataIndex(bit)), right.getKey(right.dataIndex(bit)))) {
        dataMap ^= bit;
        nodeMap |= bit;
      }
    }

    final Object[] slots = new Object[2 * Integer.bitCount(dataMap) + Integer.bitCount(nodeMap)];

    int cursor = 0;
    for (int bits = dataMap; bits != 0; bits &= bits - 1) {
      final int bit = Integer.lowestOneBit(bits);
      final boolean inLeft = (left.dataMap() & bit) != 0;
      final boolean inRight = (right.dataMap() & bit) != 0;

      final K key;
      final V value;
      if (!inLeft) {
        final int index = right.dataIndex(bit);
        key = right.getKey(index);
        value = right.getValue(index);
        add(key, value);
      } else if (!inRight) {
        final int index = left.dataIndex(bit);
        key = left.getKey(index);
        value = left.getValue(index);
        keep(key, value);
      } else {
        final int index = left.dataIndex(bit);
        key = left.getKey(index);
        value = resolve(key, left.getValue(index), right.getValue(right.dataIndex(bit)));
      }
      slots[cursor++] = key;
      slots[cursor++] = value;
    }

    cursor = slots.length;
    for (int bits = nodeMap; bits != 0; bits &= bits - 1) {
      final int bit = Integer.lowestOneBit(bits);
      slots[--cursor] = mergeChild(left, right, bit, shift);
    }

    if (holdsSlots(left, nodeMap, dataMap, slots)) {
      return left;
    }
    if (holdsSlots(right, nodeMap, dataMap, slots)) {
      return right;
    }
    return nodeOf(null, nodeMap, dataMap, slots);
  }

  // A merge can produce the slots of an operand's node, for example when the other operand holds
  // a rebuilt subset of its entries. Returning that node keeps it shared with the operand.
  private static <K, V> boolean holdsSlots(
      final CompactMapNode<K, V> node, final int nodeMap, final int dataMap, final Object[] slots) {
    if (node.nodeMap() != nodeMap || node.dataMap() != dataMap) {
      return false;
    }
    final Object[] existing = ((BitmapIndexedMapNode<K, V>) node).nodes;
    for (int i = 0; i < slots.length; i++) {
      if (existing[i] != slots[i]) {
        return false;
      }
    }
    return true;
  }

  private CompactMapNode<K, V> mergeChild(
      final CompactMapNode<K, V> left,
      final CompactMapNode<K, V> right,
      final int bit,
      final int shift) {
    final int next = shift + BIT_PARTITION_SIZE;

    if ((left.nodeMap() & bit) != 0) {
      final CompactMapNode<K, V> child = left.nodeAt(bit);
      if ((right.nodeMap() & bit) != 0) {
        return merge(child, right.nodeAt(bit), next);
      }
      if ((right.dataMap() & bit) == 0) {
        keepSubtree(child);
        return child;
      }
      final int index = right.dataIndex(bit);
      // The numbers of the incoming map lack the other entries of child. mergeEntry skips
      // them, and put adds a new key to the numbers of the receiver.
      if (fromIncoming) {
        return merge(child, singleton(right.getKey(index), right.getValue(index), next), next);
      }
      return mergeEntry(child, right.getKey(index), right.getValue(index), next);
    }

    if ((left.dataMap() & bit) == 0) {
      final CompactMapNode<K, V> child = right.nodeAt(bit);
      addSubtree(child);
      return child;
    }

    final int leftIndex = left.dataIndex(bit);
    final K key = left.getKey(leftIndex);
    final V value = left.getValue(leftIndex);
    if ((right.nodeMap() & bit) != 0) {
      return merge(singleton(key, value, next), right.nodeAt(bit), next);
    }

    final int rightIndex = right.dataIndex(bit);
    final K incomingKey = right.getKey(rightIndex);
    final V incomingValue = right.getValue(rightIndex);
    add(incomingKey, incomingValue);
    keep(key, value);
    return mergeTwoKeyValPairs(
        key, value, hashOf(key), incomingKey, incomingValue, hashOf(incomingKey), next);
  }

  // A single incoming entry follows one path through the receiver instead of a lockstep merge.
  private CompactMapNode<K, V> mergeEntry(
      final CompactMapNode<K, V> left, final K key, final V incoming, final int shift) {
    if (resolver == null) {
      return put(left, key, incoming, shift);
    }
    return resolveEntry(left, key, incoming, hashOf(key), shift);
  }

  // A common key keeps the stored key object and takes the incoming value object, even an equal
  // one.
  private CompactMapNode<K, V> put(
      final CompactMapNode<K, V> node, final K key, final V value, final int shift) {
    final MapNodeResult<K, V> details = MapNodeResult.unchanged(receiverValuesHaveStableHashCodes);
    final int keyHash = key == null ? 0 : key.hashCode();
    final CompactMapNode<K, V> result =
        (CompactMapNode<K, V>)
            node.updated(
                null, key, value, keyHash, shift, details);

    if (details.hasReplacedValue()) {
      replaced = true;
      if (details.hasReplacedValueHash()) {
        hashDelta -= keyHash ^ details.getReplacedValueHash();
      } else {
        unstableValueDelta--;
      }
    } else if (details.isModified()) {
      sizeDelta++;
      addedKey = true;
    } else {
      return result;
    }
    if (incomingValuesHaveStableHashCodes || hasStableHashCode(value)) {
      hashDelta += keyHash ^ (value == null ? 0 : value.hashCode());
    } else {
      unstableValueDelta++;
    }
    return result;
  }

  private CompactMapNode<K, V> resolveEntry(
      final CompactMapNode<K, V> left,
      final K key,
      final V incoming,
      final int keyHash,
      final int shift) {
    if (shift >= HASH_CODE_LENGTH) {
      return mergeCollisions(left, singleton(key, incoming, shift));
    }

    final int bit = bitpos(mask(keyHash, shift));
    if ((left.nodeMap() & bit) != 0) {
      final CompactMapNode<K, V> child = left.nodeAt(bit);
      final CompactMapNode<K, V> merged =
          resolveEntry(child, key, incoming, keyHash, shift + BIT_PARTITION_SIZE);
      return merged == child ? left : left.copyAndSetNode(null, bit, merged);
    }
    if ((left.dataMap() & bit) != 0) {
      final int index = left.dataIndex(bit);
      final K storedKey = left.getKey(index);
      if (Objects.equals(storedKey, key)) {
        final V existing = left.getValue(index);
        final V value = resolve(storedKey, existing, incoming);
        return value == existing ? left : left.copyAndSetValue(null, bit, value);
      }
    }
    return put(left, key, incoming, shift);
  }

  private static <K> int hashOf(final K key) {
    return key == null ? 0 : key.hashCode();
  }

  private static <K, V> CompactMapNode<K, V> singleton(
      final K key, final V value, final int shift) {
    // Past the last partition no hash bits remain, and mergeCollisions reads only the entry.
    final int bit = shift >= HASH_CODE_LENGTH ? 1 : bitpos(mask(hashOf(key), shift));
    return nodeOf(null, 0, bit, key, value);
  }

  /*
   * Combines two nodes whose keys all have the same hash code. Either node can be a singleton that
   * stands in for an inline entry of the parent.
   */
  @SuppressWarnings("unchecked")
  private CompactMapNode<K, V> mergeCollisions(
      final CompactMapNode<K, V> left, final CompactMapNode<K, V> right) {
    final int leftSize = left.payloadArity();
    final int rightSize = right.payloadArity();
    int size = leftSize;
    K[] keys = null;
    V[] values = null;
    final boolean[] matched = fromIncoming ? new boolean[leftSize] : null;

    for (int i = 0; i < rightSize; i++) {
      final K key = right.getKey(i);
      final V incoming = right.getValue(i);
      // A shared node, or one rebuilt in the same order, holds each key in the same position.
      int index = i < leftSize && Objects.equals(left.getKey(i), key) ? i : indexOf(left, key);

      final V value;
      if (index >= 0) {
        if (matched != null) {
          matched[index] = true;
        }
        final V existing = left.getValue(index);
        value = resolve(left.getKey(index), existing, incoming);
        if (value == existing) {
          continue;
        }
      } else {
        index = size++;
        value = incoming;
        add(key, value);
      }

      if (values == null) {
        // Without a new key, the result shares the key array of left.
        values = (V[]) new Object[index < leftSize ? leftSize : leftSize + rightSize];
        for (int j = 0; j < leftSize; j++) {
          values[j] = left.getValue(j);
        }
      }
      if (index >= leftSize && keys == null) {
        if (values.length == leftSize) {
          values = Arrays.copyOf(values, leftSize + rightSize);
        }
        keys = (K[]) new Object[leftSize + rightSize];
        for (int j = 0; j < leftSize; j++) {
          keys[j] = left.getKey(j);
        }
      }
      if (index >= leftSize) {
        keys[index] = key;
      }
      values[index] = value;
    }

    if (matched != null) {
      for (int i = 0; i < leftSize; i++) {
        if (!matched[i]) {
          keep(left.getKey(i), left.getValue(i));
        }
      }
    }

    if (values == null) {
      return left;
    }
    // A result with exactly the entries of the right node is that node, so that the parents can
    // match the nodes of the incoming map too.
    if (holdsEntriesOf(right, left, keys, values, size)) {
      return right;
    }
    if (keys == null) {
      // No key was added, so left is a collision node: a singleton left meets at least two distinct
      // incoming keys and always gains one or more of them.
      return PersistentTrieMap.collisionNodeWithValues(left, values);
    }
    if (values.length != size) {
      keys = Arrays.copyOf(keys, size);
      values = Arrays.copyOf(values, size);
    }
    return new HashCollisionMapNode<>(hashOf(keys[0]), keys, values);
  }

  // Compares by identity, taking the keys of left where keys is null. The keys are distinct, so
  // equal sizes and containment suffice.
  private static <K, V> boolean holdsEntriesOf(
      final CompactMapNode<K, V> node,
      final CompactMapNode<K, V> left,
      final K[] keys,
      final V[] values,
      final int size) {
    if (node.payloadArity() != size) {
      return false;
    }
    for (int i = 0; i < size; i++) {
      final K key = keys == null ? left.getKey(i) : keys[i];
      // Replacing a value leaves the keys in order, so try the same slot first.
      if (node.getKey(i) == key && node.getValue(i) == values[i]) {
        continue;
      }
      boolean found = false;
      for (int j = 0; j < size && !found; j++) {
        found = node.getKey(j) == key && node.getValue(j) == values[i];
      }
      if (!found) {
        return false;
      }
    }
    return true;
  }

  private static <K, V> int indexOf(final CompactMapNode<K, V> node, final K key) {
    for (int i = 0; i < node.payloadArity(); i++) {
      if (Objects.equals(node.getKey(i), key)) {
        return i;
      }
    }
    return -1;
  }
}
