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
import static io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode.mergeTwoKeyValPairs;
import static io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode.nodeOf;

import io.usethesource.capsule.Set;
import io.usethesource.capsule.core.PersistentTrieSet.CompactSetNode;
import io.usethesource.capsule.core.PersistentTrieSet.HashCollisionSetNode;
import java.util.Arrays;
import java.util.Objects;

/**
 * Computes union, intersection and difference by traversing the bitmaps of two persistent hash
 * tries in lockstep. The traversal can keep or drop a shared subtree without inspecting its
 * members.
 *
 * <p>The base operand supplies the members common to both sets. Union and intersection adjust
 * its size and hash code for the members added or removed. Subtraction counts the survivors so
 * that it can skip shared subtrees. A subtree present in only one operand needs a visit only
 * when its members contribute to the count.
 */
final class TrieSetAlgebra<K> {

  enum Op {
    UNION,
    INTERSECT,
    SUBTRACT
  }

  private final Op op;
  private final boolean countSurvivors;
  // The sign for members that only the left operand holds. A union uses 0, because its base
  // already counts them. An intersection uses -1, because it removes them. A subtraction uses +1,
  // because it counts the remaining members.
  private final int leftOnlySign;
  private int size;
  private int hash;

  private TrieSetAlgebra(final Op op, final PersistentTrieSet<K> base) {
    this.op = op;
    this.countSurvivors = op == Op.SUBTRACT;

    switch (op) {
      case UNION:
        this.leftOnlySign = 0;
        break;
      case INTERSECT:
        this.leftOnlySign = -1;
        break;
      default:
        this.leftOnlySign = 1;
    }

    if (!countSurvivors) {
      this.size = base.size();
      this.hash = base.hashCode();
    }
  }

  /**
   * Combines {@code base} with {@code other}. The result takes the members that both operands
   * contain from {@code base}. If the result has the same members as {@code base}, this method
   * returns {@code base} itself.
   */
  static <K> Set.Immutable<K> combine(
      final PersistentTrieSet<K> base, final PersistentTrieSet<K> other, final Op op) {
    if (base.isEmpty()) {
      return op == Op.UNION && !other.isEmpty() ? other : base;
    }
    if (other.isEmpty()) {
      return op == Op.INTERSECT ? PersistentTrieSet.of() : base;
    }
    if (base == other) {
      return op == Op.SUBTRACT ? PersistentTrieSet.of() : base;
    }

    final CompactSetNode<K> left = (CompactSetNode<K>) base.getRootNode();
    final CompactSetNode<K> right = (CompactSetNode<K>) other.getRootNode();
    final int leftBits = left.dataMap() | left.nodeMap();
    final int rightBits = right.dataMap() | right.nodeMap();

    // Roots in disjoint slots share no member.
    if ((leftBits & rightBits) == 0) {
      switch (op) {
        case UNION:
          return joinDisjointRoots(base, other);
        case INTERSECT:
          return PersistentTrieSet.of();
        default:
          return base;
      }
    }

    // For few members, following one path per member can cost less than scanning the slots of
    // each visited node. Union and subtraction iterate over other, intersection over base.
    // Subtraction has the highest threshold because the traversal also counts the survivors
    // in subtrees held only by base.
    final boolean fewMembers;
    switch (op) {
      case UNION:
        fewMembers = other.size() <= Math.max(16, base.size() / 16);
        break;
      case INTERSECT:
        fewMembers = base.size() <= 32;
        break;
      default:
        fewMembers = other.size() <= base.size() / 2;
    }
    if (fewMembers) {
      return combineMemberByMember(base, other, op);
    }

    // In merge, a null key means that the slot holds no member.
    final boolean baseHasNull = base.contains(null);
    final boolean otherHasNull = other.contains(null);
    if (baseHasNull || otherHasNull) {
      return combineWithNull(base, other, op, baseHasNull, otherHasNull);
    }

    final TrieSetAlgebra<K> state = new TrieSetAlgebra<>(op, base);
    final CompactSetNode<K> root = state.merge(left, right, 0);

    if (state.size == base.size()) {
      return base;
    }
    if (state.size == 0) {
      return PersistentTrieSet.of();
    }
    if (root == right) {
      return other;
    }
    return new PersistentTrieSet<>(root, state.hash, state.size);
  }

  private static <K> Set.Immutable<K> combineWithNull(
      final PersistentTrieSet<K> base,
      final PersistentTrieSet<K> other,
      final Op op,
      final boolean baseHasNull,
      final boolean otherHasNull) {
    final boolean resultHasNull;
    switch (op) {
      case UNION:
        resultHasNull = true;
        break;
      case INTERSECT:
        resultHasNull = baseHasNull && otherHasNull;
        break;
      default:
        resultHasNull = baseHasNull && !otherHasNull;
    }
    final Set.Immutable<K> withoutNull = combine(withoutNull(base), withoutNull(other), op);
    final Set.Immutable<K> result = resultHasNull ? withoutNull.__insert(null) : withoutNull;
    if (result.size() == base.size()) {
      return base;
    }
    return result.isEmpty() ? PersistentTrieSet.of() : result;
  }

  private static <K> PersistentTrieSet<K> withoutNull(final PersistentTrieSet<K> set) {
    return (PersistentTrieSet<K>) set.__remove(null);
  }

  private static <K> Set.Immutable<K> joinDisjointRoots(
      final PersistentTrieSet<K> base, final PersistentTrieSet<K> other) {
    final CompactSetNode<K> left = (CompactSetNode<K>) base.getRootNode();
    final CompactSetNode<K> right = (CompactSetNode<K>) other.getRootNode();
    final int leftBits = left.dataMap() | left.nodeMap();
    final int bits = leftBits | right.dataMap() | right.nodeMap();

    final Slots<K> slots = new Slots<>(Integer.bitCount(bits));
    for (int remaining = bits; remaining != 0; remaining &= remaining - 1) {
      final int bit = Integer.lowestOneBit(remaining);
      slots.copySlot((leftBits & bit) != 0 ? left : right, bit);
    }

    return new PersistentTrieSet<>(
        slots.build(), base.hashCode() + other.hashCode(), base.size() + other.size());
  }

  private static <K> Set.Immutable<K> combineMemberByMember(
      final PersistentTrieSet<K> base, final PersistentTrieSet<K> other, final Op op) {
    final Set.Transient<K> editor = base.asTransient();
    final boolean modified;
    switch (op) {
      case UNION:
        modified = editor.__insertAll(other);
        break;
      case INTERSECT:
        modified = editor.__retainAll(other);
        break;
      default:
        modified = editor.__removeAll(other);
    }
    if (!modified) {
      return base;
    }
    return editor.isEmpty() ? PersistentTrieSet.of() : editor.freeze();
  }

  private void countKey(final K key, final int sign) {
    size += sign;
    hash += sign * key.hashCode();
  }

  private void countTree(final CompactSetNode<K> node, final int sign) {
    for (int i = 0; i < node.payloadArity(); i++) {
      countKey(node.getKey(i), sign);
    }
    for (int i = 0; i < node.nodeArity(); i++) {
      countTree(node.getNode(i), sign);
    }
  }

  private CompactSetNode<K> merge(
      final CompactSetNode<K> left, final CompactSetNode<K> right, final int shift) {
    if (left == right) {
      return op == Op.SUBTRACT ? nodeOf(null) : left;
    }
    if (shift >= HASH_CODE_LENGTH) {
      return mergeCollisions(left, right);
    }

    final int leftBits = left.dataMap() | left.nodeMap();
    final int rightBits = right.dataMap() | right.nodeMap();
    // Only a union can hold a slot that the left node lacks.
    final int bits = op == Op.UNION ? leftBits | rightBits : leftBits;
    final int capacity = Integer.bitCount(bits);

    boolean changed = false;
    Slots<K> slots = null;

    for (int remaining = bits; remaining != 0; remaining &= remaining - 1) {
      final int bit = Integer.lowestOneBit(remaining);
      final boolean leftIsKey = (left.dataMap() & bit) != 0;
      final boolean rightIsKey = (right.dataMap() & bit) != 0;
      final K leftKey = leftIsKey ? left.getKey(left.dataIndex(bit)) : null;
      final K rightKey = rightIsKey ? right.getKey(right.dataIndex(bit)) : null;
      final CompactSetNode<K> leftChild = (left.nodeMap() & bit) != 0 ? left.nodeAt(bit) : null;
      final CompactSetNode<K> rightChild = (right.nodeMap() & bit) != 0 ? right.nodeAt(bit) : null;

      K key = null;
      CompactSetNode<K> child = null;

      if ((rightBits & bit) == 0) {
        if (leftOnlySign != 0) {
          count(leftKey, leftChild, leftOnlySign);
        }
        if (op != Op.INTERSECT) {
          key = leftKey;
          child = leftChild;
        }
      } else if ((leftBits & bit) == 0) {
        count(rightKey, rightChild, 1);
        key = rightKey;
        child = rightChild;
      } else if (leftIsKey && rightIsKey) {
        if (matches(leftKey, rightKey)) {
          if (op != Op.SUBTRACT) {
            key = leftKey;
          }
        } else if (op == Op.UNION) {
          countKey(rightKey, 1);
          child =
              mergeTwoKeyValPairs(
                  leftKey, hashOf(leftKey), rightKey, hashOf(rightKey), shift + BIT_PARTITION_SIZE);
        } else if (op == Op.INTERSECT) {
          countKey(leftKey, -1);
        } else {
          key = leftKey;
          countKey(leftKey, 1);
        }
      } else {
        final int next = shift + BIT_PARTITION_SIZE;
        final CompactSetNode<K> merged =
            merge(
                leftChild != null ? leftChild : singleton(leftKey, next),
                rightChild != null ? rightChild : singleton(rightKey, next),
                next);
        // A canonical trie holds a lone member inline in the parent.
        if (merged.hasNodes() || merged.payloadArity() > 1) {
          child = merged;
        } else if (merged.payloadArity() == 1) {
          key = merged.getKey(0);
        }
      }

      if (!changed) {
        if (key == leftKey && child == leftChild) {
          continue;
        }
        changed = true;
        final int unchangedPrefix = leftBits & (bit - 1);
        if (unchangedPrefix != 0) {
          slots = new Slots<>(capacity);
          for (int prefix = unchangedPrefix; prefix != 0; prefix &= prefix - 1) {
            slots.copySlot(left, Integer.lowestOneBit(prefix));
          }
        }
      }

      if (key != null || child != null) {
        if (slots == null) {
          slots = new Slots<>(capacity);
        }
        if (key != null) {
          slots.addKey(bit, key);
        } else {
          slots.addChild(bit, child);
        }
      }
    }

    if (!changed) {
      return left;
    }
    if (slots == null) {
      return nodeOf(null);
    }
    // A union or intersection can reproduce a node of the other operand. Keeping that node keeps
    // the result's nodes shared with the operand.
    if (slots.holdsSlotsOf(right)) {
      return right;
    }
    return slots.build();
  }

  private void count(final K key, final CompactSetNode<K> child, final int sign) {
    if (child == null) {
      countKey(key, sign);
    } else {
      countTree(child, sign);
    }
  }

  private boolean matches(final K left, final K right) {
    // A trie calls equals on its stored member. Intersection asks the right operand for
    // membership, and union and subtraction update the left one.
    return op == Op.INTERSECT ? Objects.equals(right, left) : Objects.equals(left, right);
  }

  private static <K> int hashOf(final K key) {
    return key.hashCode();
  }

  private CompactSetNode<K> singleton(final K key, final int shift) {
    final int keyHash = hashOf(key);
    // Past the last partition no hash bits remain, and mergeCollisions reads only the member.
    final int bit = shift >= HASH_CODE_LENGTH ? 1 : bitpos(mask(keyHash, shift));
    return nodeOf(null, bit, key, keyHash);
  }

  /**
   * Combines two nodes whose members all have the same hash code. Either node can be a
   * singleton standing in for an inline member of the parent.
   */
  private CompactSetNode<K> mergeCollisions(
      final CompactSetNode<K> left, final CompactSetNode<K> right) {
    final int leftSize = left.payloadArity();
    Object[] keys = null;
    int resultSize;

    if (op == Op.UNION) {
      resultSize = leftSize;
      for (int i = 0; i < right.payloadArity(); i++) {
        final K incoming = right.getKey(i);
        if (containsLeft(left, incoming)) {
          continue;
        }
        if (keys == null) {
          keys = copyPrefix(left, leftSize, leftSize + right.payloadArity());
        }
        keys[resultSize++] = incoming;
        countKey(incoming, 1);
      }
    } else {
      resultSize = 0;
      for (int i = 0; i < leftSize; i++) {
        final K key = left.getKey(i);
        final boolean present = containsRight(right, key);
        if (op == Op.INTERSECT ? present : !present) {
          if (keys != null) {
            keys[resultSize] = key;
          }
          resultSize++;
          if (countSurvivors) {
            countKey(key, 1);
          }
        } else {
          if (keys == null) {
            keys = copyPrefix(left, resultSize, leftSize);
          }
          if (!countSurvivors) {
            countKey(key, -1);
          }
        }
      }
    }

    if (keys == null) {
      return left;
    }
    if (resultSize == 0) {
      return nodeOf(null);
    }

    @SuppressWarnings("unchecked")
    final K first = (K) keys[0];
    if (resultSize == 1) {
      // The parent inlines a lone member, so the slot of this singleton does not matter.
      return singleton(first, 0);
    }
    // A result with exactly the members of the right node is that node, so that the parents can
    // match the nodes of the right operand too.
    if (holdsMembersOf(right, keys, resultSize)) {
      return right;
    }
    @SuppressWarnings("unchecked")
    final K[] result = (K[]) (resultSize == keys.length ? keys : Arrays.copyOf(keys, resultSize));
    return new HashCollisionSetNode<>(hashOf(first), result);
  }

  // Compares by identity. The members are distinct, so equal lengths and containment suffice.
  private static <K> boolean holdsMembersOf(
      final CompactSetNode<K> node, final Object[] keys, final int length) {
    if (node.payloadArity() != length) {
      return false;
    }
    for (int i = 0; i < length; i++) {
      boolean found = false;
      for (int j = 0; j < length && !found; j++) {
        found = node.getKey(j) == keys[i];
      }
      if (!found) {
        return false;
      }
    }
    return true;
  }

  private static <K> Object[] copyPrefix(
      final CompactSetNode<K> node, final int length, final int capacity) {
    final Object[] copy = new Object[capacity];
    for (int i = 0; i < length; i++) {
      copy[i] = node.getKey(i);
    }
    return copy;
  }

  private static <K> boolean containsLeft(final CompactSetNode<K> left, final K incoming) {
    for (int i = 0; i < left.payloadArity(); i++) {
      if (Objects.equals(left.getKey(i), incoming)) {
        return true;
      }
    }
    return false;
  }

  private boolean containsRight(final CompactSetNode<K> right, final K leftKey) {
    for (int i = 0; i < right.payloadArity(); i++) {
      if (matches(leftKey, right.getKey(i))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Collects the slots of a new node in ascending bitmap order, writing members forwards and
   * children backwards as {@code BitmapIndexedSetNode} stores them.
   */
  private static final class Slots<K> {

    private final Object[] buffer;
    private int dataMap;
    private int nodeMap;
    private int keyCount;
    private int childCount;

    Slots(final int capacity) {
      this.buffer = new Object[capacity];
    }

    void copySlot(final CompactSetNode<K> node, final int bit) {
      if ((node.dataMap() & bit) != 0) {
        addKey(bit, node.getKey(node.dataIndex(bit)));
      } else {
        addChild(bit, node.nodeAt(bit));
      }
    }

    void addKey(final int bit, final K key) {
      dataMap |= bit;
      buffer[keyCount++] = key;
    }

    void addChild(final int bit, final CompactSetNode<K> child) {
      nodeMap |= bit;
      buffer[buffer.length - ++childCount] = child;
    }

    boolean holdsSlotsOf(final CompactSetNode<K> node) {
      if (node.dataMap() != dataMap || node.nodeMap() != nodeMap) {
        return false;
      }
      for (int i = 0; i < keyCount; i++) {
        if (buffer[i] != node.getKey(i)) {
          return false;
        }
      }
      for (int i = 0; i < childCount; i++) {
        if (buffer[buffer.length - 1 - i] != node.getNode(i)) {
          return false;
        }
      }
      return true;
    }

    CompactSetNode<K> build() {
      final int length = keyCount + childCount;
      if (length == 0) {
        return nodeOf(null);
      }
      if (length == buffer.length) {
        return nodeOf(null, nodeMap, dataMap, buffer);
      }
      final Object[] packed = Arrays.copyOf(buffer, length);
      System.arraycopy(buffer, buffer.length - childCount, packed, keyCount, childCount);
      return nodeOf(null, nodeMap, dataMap, packed);
    }
  }
}
