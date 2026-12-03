/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode.BIT_COUNT_OF_INDEX;
import static io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode.BIT_PARTITION_SIZE;
import static io.usethesource.capsule.core.PersistentRelaxedVector.childCapacity;

import io.usethesource.capsule.annotation.VisibleForTesting;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;

/**
 * Spine operations that add a full buffer as a leaf at one end of a tree. Builder flushes and
 * persistent flushes into a tree with inner nodes first call {@link #extendRow}. So does {@code
 * ClosedRepair.boundary} when a concatenation packs exactly one full leaf next to such a tree. A
 * builder flush calls {@link #pushLeafAtRight} or {@link #insertLeafAtLeft} if the tree has no
 * inner node or if {@code extendRow} returns {@code null}. These two methods can leave short inner
 * nodes on the builder's pending edge for {@link ClosedRepair#seal} to repair. A builder passes its
 * mutator, so that it can later write the new nodes in place. A persistent flush or {@code
 * boundary} passes {@code null}, and then {@code extendRow} extends only a row whose edge leaf is
 * full.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
final class RelaxedRebalance {

  static final int M = BIT_COUNT_OF_INDEX;

  private RelaxedRebalance() {}

  /**
   * Number of slots used in the node's content array (children for an inner, elements for a leaf).
   */
  static int slotCount(AbstractVectorNode<?> node) {
    if (node instanceof ContentVectorNode) {
      return ((ContentVectorNode<?>) node).content.length;
    }
    return ((InnerVectorNode<?>) node).content.length;
  }

  /**
   * Sum of child slot counts. For an inner just above the leaves this is the total element count;
   * for a deeper inner it is the total grandchild count.
   */
  @VisibleForTesting
  static int subtreeBranchCount(AbstractVectorNode<?> innerNode) {
    int total = 0;
    for (Object child : ((InnerVectorNode<?>) innerNode).content) {
      total += slotCount((AbstractVectorNode<?>) child);
    }
    return total;
  }

  /**
   * Returns the child at {@code slot}. Caller must guarantee that {@code innerNode} is an {@link
   * InnerVectorNode}.
   */
  static <K> AbstractVectorNode<K> innerChild(AbstractVectorNode<K> innerNode, int slot) {
    return (AbstractVectorNode<K>) ((InnerVectorNode<K>) innerNode).content[slot];
  }

  /** Build an inner node from {@code children}, choosing shape from sizes. */
  @VisibleForTesting
  static <K> AbstractVectorNode<K> wrapChildren(
      AbstractVectorNode<K>[] children, int[] cumulativeSizes, int parentShift) {
    return wrapChildren(null, children, cumulativeSizes, parentShift);
  }

  /**
   * Mutator-aware variant: tags the new node with {@code mutator}, so that the transient builder
   * that owns it can later write the node in place. Persistent callers pass {@code null}.
   */
  static <K> AbstractVectorNode<K> wrapChildren(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      AbstractVectorNode<K>[] children,
      int[] cumulativeSizes,
      int parentShift) {
    if (isFullForShape(cumulativeSizes, parentShift)) {
      // A Regular node's size table follows from parentShift, so the node does not store the
      // caller's table.
      return new InnerVectorNode<>(mutator, children, InnerVectorNode.EMPTY_INT_ARRAY);
    }
    return new InnerVectorNode<>(mutator, children, cumulativeSizes);
  }

  /**
   * Whether the supplied size table matches the Regular contract: every child <em>except possibly
   * the last</em> is exactly {@code 1 << parentShift} elements wide. A partial last child still
   * allows bit-shift navigation, since for valid indices {@code i >>> parentShift} addresses the
   * correct slot, and the within-child remainder fits the partial last subtree.
   */
  private static boolean isFullForShape(int[] cumulativeSizes, int parentShift) {
    final int fullChildSize = childCapacity(parentShift);
    int previousOffset = 0;
    for (int i = 0; i < cumulativeSizes.length - 1; i++) {
      if (cumulativeSizes[i] - previousOffset != fullChildSize) {
        return false;
      }
      previousOffset = cumulativeSizes[i];
    }
    return true;
  }

  /** Last child weight is the remaining span after the last interior boundary. */
  static int lastChildSize(AbstractVectorNode<?> parent, int parentTotalSize, int parentShift) {
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) parent;
    if (inner.cumulativeSizes.length != 0) {
      final int[] cuts = inner.cumulativeSizes;
      return parentTotalSize - cuts[cuts.length - 1];
    }
    final int arity = inner.content.length;
    final int fullChildSize = childCapacity(parentShift);
    return parentTotalSize - (arity - 1) * fullChildSize;
  }

  /** Size of {@code parent}'s first child. */
  static int firstChildSize(AbstractVectorNode<?> parent, int parentTotalSize, int parentShift) {
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) parent;
    if (inner.cumulativeSizes.length != 0) {
      return inner.cumulativeSizes[0];
    }
    final int arity = inner.content.length;
    final int fullChildSize = childCapacity(parentShift);
    return arity == 1 ? parentTotalSize : fullChildSize;
  }

  /** Only the total changes. Even a borrowed table remains valid. */
  static <K> AbstractVectorNode<K> replaceLastChild(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      AbstractVectorNode<K> parent,
      AbstractVectorNode<K> newLast) {
    final InnerVectorNode<K> inner = (InnerVectorNode<K>) parent;
    return inner.replacePreservingCuts(mutator, inner.content.length - 1, newLast);
  }

  /** A tree root and its shift, as the spine edits return them. */
  static final class ShiftRoot<K> {
    final AbstractVectorNode<K> root;
    final int shift;

    ShiftRoot(AbstractVectorNode<K> root, int shift) {
      this.root = root;
      this.shift = shift;
    }
  }

  /**
   * Build a new inner appending {@code newChild} to {@code parent}. Caller guarantees {@code arity
   * < M}.
   */
  @VisibleForTesting
  static <K> AbstractVectorNode<K> appendChild(
      AbstractVectorNode<K> parent,
      int parentTotalSize,
      int parentShift,
      AbstractVectorNode<K> newChild) {
    return appendChild(null, parent, parentTotalSize, parentShift, newChild);
  }

  /**
   * Mutator-aware variant of {@link #appendChild}; tags the new node with {@code mutator}. A
   * Regular parent stays Regular only when its last child is full, because that child becomes a
   * non-last child.
   */
  static <K> AbstractVectorNode<K> appendChild(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      AbstractVectorNode<K> parent,
      int parentTotalSize,
      int parentShift,
      AbstractVectorNode<K> newChild) {
    final InnerVectorNode<K> inner = (InnerVectorNode<K>) parent;
    final int arity = inner.content.length;
    final AbstractVectorNode<K>[] newChildren = java.util.Arrays.copyOf(inner.content, arity + 1);
    newChildren[arity] = newChild;
    if (!inner.isRegular()) {
      final int[] cuts = java.util.Arrays.copyOf(inner.cumulativeSizes, arity);
      cuts[arity - 1] = parentTotalSize;
      return InnerVectorNode.withCuts(mutator, newChildren, cuts);
    }
    if (lastChildSize(parent, parentTotalSize, parentShift) == childCapacity(parentShift)) {
      return new InnerVectorNode<>(mutator, newChildren, InnerVectorNode.EMPTY_INT_ARRAY);
    }
    final int[] cumulative = new int[arity];
    for (int i = 1; i < arity; i++) {
      cumulative[i - 1] = inner.childOffset(i, parentShift);
    }
    cumulative[arity - 1] = parentTotalSize;
    return InnerVectorNode.withCuts(mutator, newChildren, cumulative);
  }

  // Extending a row creates neither a new level nor a short child.
  // Return null on overflow, before allocating or changing any node.
  static <K> InnerVectorNode<K> extendRow(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      InnerVectorNode<K> parent,
      int level,
      int size,
      boolean right,
      Object[] buffer) {
    final int childCount = parent.content.length;
    if (level == BIT_PARTITION_SIZE) {
      // Persistent flushes and ClosedRepair.boundary leave partial edge leaves to the join's
      // packing rule.
      if (childCount == M
          || (mutator == null && slotCount(parent.content[right ? childCount - 1 : 0]) != M)) {
        return null;
      }
      final ContentVectorNode<K> leaf = new ContentVectorNode<>(mutator, buffer);
      return (InnerVectorNode<K>)
          (right
              ? appendChild(mutator, parent, size, level, leaf)
              : prependChild(mutator, parent, level, leaf, M));
    }
    final int childSize =
        right ? lastChildSize(parent, size, level) : firstChildSize(parent, size, level);
    if (childSize == childCapacity(level)) {
      return null;
    }
    final InnerVectorNode<K> child =
        (InnerVectorNode<K>) parent.content[right ? childCount - 1 : 0];
    final InnerVectorNode<K> next =
        extendRow(mutator, child, level - BIT_PARTITION_SIZE, childSize, right, buffer);
    if (next == null) {
      return null;
    }
    return (InnerVectorNode<K>)
        (right
            ? replaceLastChild(mutator, parent, next)
            : replaceFirstChildShiftSizes(mutator, parent, level, next, M));
  }

  /** Append a full leaf to the builder's right edge. */
  static <K> ShiftRoot<K> pushLeafAtRight(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      AbstractVectorNode<K> root,
      int treeLength,
      int shift,
      ContentVectorNode<K> newLeaf,
      int newLeafSize) {
    if (treeLength == 0) {
      return new ShiftRoot<>(newLeaf, 0);
    }
    if (root instanceof ContentVectorNode) {
      final int existingLeafSize = ((ContentVectorNode<?>) root).content.length;
      final AbstractVectorNode<K>[] children =
          (AbstractVectorNode<K>[]) new AbstractVectorNode[] {root, newLeaf};
      final int[] cumulative = {existingLeafSize, existingLeafSize + newLeafSize};
      return new ShiftRoot<>(
          wrapChildren(mutator, children, cumulative, BIT_PARTITION_SIZE), BIT_PARTITION_SIZE);
    }

    final int arity = slotCount(root);

    if (shift == BIT_PARTITION_SIZE) {
      if (arity < M) {
        return new ShiftRoot<>(appendChild(mutator, root, treeLength, shift, newLeaf), shift);
      }
      final AbstractVectorNode<K> newPath =
          PersistentRelaxedVector.newPath(mutator, newLeaf, BIT_PARTITION_SIZE);
      final AbstractVectorNode<K>[] children =
          (AbstractVectorNode<K>[]) new AbstractVectorNode[] {root, newPath};
      final int[] cumulative = {treeLength, treeLength + newLeafSize};
      return new ShiftRoot<>(
          wrapChildren(mutator, children, cumulative, shift + BIT_PARTITION_SIZE),
          shift + BIT_PARTITION_SIZE);
    }

    final AbstractVectorNode<K> lastChild = innerChild(root, arity - 1);
    final int lastChildSize = lastChildSize(root, treeLength, shift);
    if (lastChildSize < childCapacity(shift)) {
      final ShiftRoot<K> deeper =
          pushLeafAtRight(
              mutator, lastChild, lastChildSize, shift - BIT_PARTITION_SIZE, newLeaf, newLeafSize);
      if (deeper.shift == shift - BIT_PARTITION_SIZE) {
        return new ShiftRoot<>(replaceLastChild(mutator, root, deeper.root), shift);
      }
      // The child grew a level: slot 1 of its new root is the path to the new leaf, which
      // this node appends if it has a free slot.
      if (deeper.shift != shift) {
        throw new IllegalStateException(
            "pushLeafAtRight expected deeper.shift " + shift + ", got " + deeper.shift);
      }
      final AbstractVectorNode<K> newSibling = innerChild(deeper.root, 1);
      if (arity < M) {
        return new ShiftRoot<>(appendChild(mutator, root, treeLength, shift, newSibling), shift);
      }
      // Extend the returned path by one level. Rebuilding it at each split costs 1 + ... + height.
      final AbstractVectorNode<K> newRightPath =
          PersistentRelaxedVector.newPath(mutator, newSibling, BIT_PARTITION_SIZE);
      final AbstractVectorNode<K>[] grownChildren =
          (AbstractVectorNode<K>[]) new AbstractVectorNode[] {root, newRightPath};
      final int[] grownCumulative = {treeLength, treeLength + newLeafSize};
      return new ShiftRoot<>(
          wrapChildren(mutator, grownChildren, grownCumulative, shift + BIT_PARTITION_SIZE),
          shift + BIT_PARTITION_SIZE);
    }

    if (arity < M) {
      final AbstractVectorNode<K> newPath =
          PersistentRelaxedVector.newPath(mutator, newLeaf, shift - BIT_PARTITION_SIZE);
      return new ShiftRoot<>(appendChild(mutator, root, treeLength, shift, newPath), shift);
    }
    final AbstractVectorNode<K> newPath = PersistentRelaxedVector.newPath(mutator, newLeaf, shift);
    final AbstractVectorNode<K>[] children =
        (AbstractVectorNode<K>[]) new AbstractVectorNode[] {root, newPath};
    final int[] cumulative = {treeLength, treeLength + newLeafSize};
    return new ShiftRoot<>(
        wrapChildren(mutator, children, cumulative, shift + BIT_PARTITION_SIZE),
        shift + BIT_PARTITION_SIZE);
  }

  /**
   * Prepend {@code newFirst} as the new leftmost child of {@code parent}, returning a fresh inner
   * whose remaining children are {@code parent}'s children shifted right by one. The symmetric
   * counterpart of {@link #appendChild}; used by {@link #insertLeafAtLeft} when the parent has room
   * for one more child. Caller guarantees {@code slotCount(parent) < M}.
   */
  static <K> AbstractVectorNode<K> prependChild(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      AbstractVectorNode<K> parent,
      int parentShift,
      AbstractVectorNode<K> newFirst,
      int newFirstSize) {
    final AbstractVectorNode[] content = ((InnerVectorNode<K>) parent).content;
    final int arity = content.length;
    final AbstractVectorNode<K>[] newChildren =
        (AbstractVectorNode<K>[]) new AbstractVectorNode[arity + 1];
    System.arraycopy(content, 0, newChildren, 1, arity);
    newChildren[0] = newFirst;
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) parent;
    if (inner.isRegular() && newFirstSize == childCapacity(parentShift)) {
      return new InnerVectorNode<>(mutator, newChildren, InnerVectorNode.EMPTY_INT_ARRAY);
    }
    final int[] cuts = new int[arity];
    for (int i = 0; i < arity; i++) {
      cuts[i] = newFirstSize + inner.childOffset(i, parentShift);
    }
    return InnerVectorNode.withCuts(mutator, newChildren, cuts);
  }

  /**
   * Replace the first child of {@code parent} with {@code newFirst}, knowing that the new first
   * child differs from the old first child by exactly {@code addedSize} extra elements grafted on.
   * Shift each interior boundary by {@code addedSize}.
   *
   * <p>A Regular parent reaches this method only with arity 1: {@link #insertLeafAtLeft} descends
   * into a first child only while it holds fewer than {@code childCapacity(shift)} elements, and
   * every non-last child of a Regular node is full.
   */
  static <K> AbstractVectorNode<K> replaceFirstChildShiftSizes(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      AbstractVectorNode<K> parent,
      int parentShift,
      AbstractVectorNode<K> newFirst,
      int addedSize) {
    final InnerVectorNode<K> inner = (InnerVectorNode<K>) parent;
    final int arity = inner.content.length;
    // A newly full first child may make the table redundant. In that case
    // recheck all interior boundaries below.
    if (inner.canResize(mutator)
        && !inner.isRegular()
        && inner.cumulativeSizes[0] + addedSize < childCapacity(parentShift)) {
      inner.content[0] = newFirst;
      for (int i = 0; i < arity - 1; i++) {
        inner.cumulativeSizes[i] += addedSize;
      }
      return inner;
    }
    final AbstractVectorNode<K>[] children =
        (AbstractVectorNode<K>[]) new AbstractVectorNode[arity];
    System.arraycopy(inner.content, 1, children, 1, arity - 1);
    children[0] = newFirst;
    if (inner.isRegular() && arity != 1) {
      throw new IllegalStateException("Regular parent expects arity 1, got " + arity);
    }
    boolean regular = true;
    final int[] cuts = inner.cumulativeSizes.clone();
    for (int i = 0; i < cuts.length; i++) {
      cuts[i] += addedSize;
      regular &= cuts[i] == (long) (i + 1) * childCapacity(parentShift);
    }
    return InnerVectorNode.withCuts(
        mutator, children, regular ? InnerVectorNode.EMPTY_INT_ARRAY : cuts);
  }

  /** Prepend a full leaf to the builder's left edge. */
  static <K> ShiftRoot<K> insertLeafAtLeft(
      java.util.concurrent.atomic.AtomicReference<Thread> mutator,
      AbstractVectorNode<K> root,
      int treeLength,
      int shift,
      ContentVectorNode<K> newLeftLeaf,
      int leafSize) {
    if (newLeftLeaf == null) {
      throw new IllegalStateException("insertLeafAtLeft: newLeftLeaf must not be null");
    }
    if (leafSize != newLeftLeaf.content.length) {
      throw new IllegalStateException(
          "insertLeafAtLeft: leafSize "
              + leafSize
              + " != content.length "
              + newLeftLeaf.content.length);
    }
    if (treeLength < 0) {
      throw new IllegalStateException("insertLeafAtLeft: treeLength " + treeLength + " < 0");
    }
    if (shift < 0 || shift % BIT_PARTITION_SIZE != 0) {
      throw new IllegalStateException(
          "insertLeafAtLeft: shift "
              + shift
              + " is not a non-negative multiple of "
              + BIT_PARTITION_SIZE);
    }
    if (treeLength == 0) {
      if (root != PersistentRelaxedVector.EMPTY_NODE) {
        throw new IllegalStateException(
            "insertLeafAtLeft: treeLength == 0 but root is not the singleton EMPTY_NODE");
      }
      return new ShiftRoot<>(newLeftLeaf, 0);
    }
    if (root instanceof ContentVectorNode) {
      final int existingLeafSize = ((ContentVectorNode<?>) root).content.length;
      final AbstractVectorNode<K>[] children =
          (AbstractVectorNode<K>[]) new AbstractVectorNode[] {newLeftLeaf, root};
      final int[] cumulative = {leafSize, leafSize + existingLeafSize};
      return new ShiftRoot<>(
          wrapChildren(mutator, children, cumulative, BIT_PARTITION_SIZE), BIT_PARTITION_SIZE);
    }

    final int arity = slotCount(root);

    if (shift == BIT_PARTITION_SIZE) {
      if (arity < M) {
        return new ShiftRoot<>(prependChild(mutator, root, shift, newLeftLeaf, leafSize), shift);
      }
      final AbstractVectorNode<K> newPath =
          PersistentRelaxedVector.newPath(mutator, newLeftLeaf, BIT_PARTITION_SIZE);
      final AbstractVectorNode<K>[] children =
          (AbstractVectorNode<K>[]) new AbstractVectorNode[] {newPath, root};
      final int[] cumulative = {leafSize, leafSize + treeLength};
      return new ShiftRoot<>(
          wrapChildren(mutator, children, cumulative, shift + BIT_PARTITION_SIZE),
          shift + BIT_PARTITION_SIZE);
    }

    final AbstractVectorNode<K> firstChild = innerChild(root, 0);
    final int firstChildSize = firstChildSize(root, treeLength, shift);
    if (firstChildSize < childCapacity(shift)) {
      final ShiftRoot<K> deeper =
          insertLeafAtLeft(
              mutator,
              firstChild,
              firstChildSize,
              shift - BIT_PARTITION_SIZE,
              newLeftLeaf,
              leafSize);
      if (deeper.shift == shift - BIT_PARTITION_SIZE) {
        return new ShiftRoot<>(
            replaceFirstChildShiftSizes(mutator, root, shift, deeper.root, leafSize), shift);
      }
      // The child grew a level: slot 0 of its new root is the path to the new leaf, which
      // this node prepends if it has a free slot.
      if (deeper.shift != shift) {
        throw new IllegalStateException(
            "insertLeafAtLeft: deeper.shift "
                + deeper.shift
                + " not in {"
                + (shift - BIT_PARTITION_SIZE)
                + ", "
                + shift
                + "}"
                + " (parent shift="
                + shift
                + ", arity="
                + arity
                + ", treeLength="
                + treeLength
                + ", firstChildSize="
                + firstChildSize
                + ")");
      }
      final AbstractVectorNode<K> newSibling = innerChild(deeper.root, 0);
      if (arity < M) {
        return new ShiftRoot<>(prependChild(mutator, root, shift, newSibling, leafSize), shift);
      }
      final AbstractVectorNode<K> newLeftPath =
          PersistentRelaxedVector.newPath(mutator, newSibling, BIT_PARTITION_SIZE);
      final AbstractVectorNode<K>[] grownChildren =
          (AbstractVectorNode<K>[]) new AbstractVectorNode[] {newLeftPath, root};
      final int[] grownCumulative = {leafSize, leafSize + treeLength};
      return new ShiftRoot<>(
          wrapChildren(mutator, grownChildren, grownCumulative, shift + BIT_PARTITION_SIZE),
          shift + BIT_PARTITION_SIZE);
    }

    if (arity < M) {
      final AbstractVectorNode<K> newPath =
          PersistentRelaxedVector.newPath(mutator, newLeftLeaf, shift - BIT_PARTITION_SIZE);
      return new ShiftRoot<>(prependChild(mutator, root, shift, newPath, leafSize), shift);
    }
    final AbstractVectorNode<K> newPath =
        PersistentRelaxedVector.newPath(mutator, newLeftLeaf, shift);
    final AbstractVectorNode<K>[] children =
        (AbstractVectorNode<K>[]) new AbstractVectorNode[] {newPath, root};
    final int[] cumulative = {leafSize, leafSize + treeLength};
    return new ShiftRoot<>(
        wrapChildren(mutator, children, cumulative, shift + BIT_PARTITION_SIZE),
        shift + BIT_PARTITION_SIZE);
  }

  /** Copy of {@code src} without the element at {@code index}. */
  static Object[] copyWithout(Object[] src, int index) {
    final Object[] dst = new Object[src.length - 1];
    System.arraycopy(src, 0, dst, 0, index);
    System.arraycopy(src, index + 1, dst, index, dst.length - index);
    return dst;
  }
}
