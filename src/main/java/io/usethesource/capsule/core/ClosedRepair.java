/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.EdgeTransfer;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.RelaxedRebalance.ShiftRoot;
import java.util.Arrays;

/**
 * Restores the half-full invariant along edited paths. Each level rewrites a bounded window of
 * siblings. A join may also pack a separate window of up to four rows below the root to avoid a new
 * level. Only a builder may defer repair, and only on its pending edge, which {@link #seal}
 * repairs.
 *
 * <p>The entry points are {@code flush}, {@code cut}, {@code slice}, {@code concat}, the two {@code
 * edit} methods, {@code pop} with {@code result}, and {@code seal}. This class uses these terms:
 *
 * <ul>
 *   <li>A <em>closed</em> tree has no pending edge, and a closed row is not on one. Every non-root
 *       node of a closed tree has 16 to 32 entries.
 *   <li>A <em>row</em> is an inner node whose children are leaves.
 *   <li>A <em>packet</em> is an operand of at most {@code PACKET} elements. {@code concat} can
 *       repack a packet and the facing buffer of the other operand into full leaves and a new outer
 *       buffer.
 *   <li>The <em>seam</em> is the tail of the left operand and the head of the right operand.
 *   <li>A <em>bridge</em> is the left tail that a join places between the left tree and a full row
 *       of the right operand.
 *   <li>A <em>peer</em> is a sibling that a writer merges into its output.
 *   <li>A <em>donor</em> is the adjacent leaf that gives elements to, or merges with, a leaf that a
 *       delete would leave short.
 *   <li>A <em>reserve</em> is the retained sibling next to a trimmed child. A trim passes the
 *       reserve back whole unless the trimmed child needs entries from it.
 *   <li>The <em>carry</em> is the element that an edge transfer passes from leaf to leaf between
 *       the edit index and a buffer.
 * </ul>
 */
@SuppressWarnings({"unchecked", "rawtypes"})
final class ClosedRepair<K> {
  private static final int BITS = PersistentRelaxedVector.BIT_PARTITION_SIZE;
  private static final int MAX = 1 << BITS;
  private static final int MIN = MAX / 2;
  private static final Object[] EMPTY = new Object[0];
  // At most eight full leaves plus the adjacent outer buffer. A tree
  // with a non-root inner level already needs two half-full rows.
  private static final int PACKET = MIN * MIN;
  private static final int SLACK = 2;

  // A writer keeps one policy throughout its descent, including nested
  // joins. Builder edits must not borrow private cuts when resizing.
  private enum Mode {
    COPY,
    SEAL,
    JOIN,
    FLUSH,
    INSERT,
    DELETE,
    BUILDER_INSERT,
    BUILDER_DELETE;

    boolean inserts() {
      return this == INSERT || this == BUILDER_INSERT;
    }

    boolean deletes() {
      return this == DELETE || this == BUILDER_DELETE;
    }

    boolean builderEdit() {
      return this == BUILDER_INSERT || this == BUILDER_DELETE;
    }
  }

  private final Mode mode;

  private AbstractVectorNode first;
  private AbstractVectorNode second;
  private int firstSize;
  private int rootShift;

  // Child range to replace on return to the parent.
  private int start;
  private int end;

  private int shift;
  private int remaining;
  private Object[] data;
  private int[] table;
  private int used;
  private int total;

  ClosedRepair() {
    this(Mode.COPY);
  }

  private ClosedRepair(Mode mode) {
    this.mode = mode;
  }

  private void begin(int level, int slots) {
    begin(level, slots, false);
  }

  private void begin(int level, int slots, boolean fillRight) {
    shift = level;
    first = null;
    second = null;
    int width = slots <= MAX ? slots : Math.min(MAX, slots - MIN);
    // On interior insertions share spare capacity between both outputs.
    // Directional flushes and joins keep room on the growing edge.
    if (mode.inserts() && slots > MAX) {
      width = (slots + 1) / 2;
    }
    if (fillRight && slots > MAX) {
      width = slots - width;
    }
    remaining = slots - width;
    allocate(width);
  }

  private void allocate(int capacity) {
    data = shift == 0 ? new Object[capacity] : new AbstractVectorNode[capacity];
    table = InnerVectorNode.EMPTY_INT_ARRAY;
    used = 0;
    total = 0;
  }

  private void finishBlock() {
    final AbstractVectorNode node =
        shift == 0
            ? new ContentVectorNode<>(data)
            : InnerVectorNode.withCuts(null, (AbstractVectorNode[]) data, table);
    if (first == null) {
      first = node;
      firstSize = shift == 0 ? used : total;
    } else {
      second = node;
    }
    if (remaining > 0) {
      allocate(remaining);
      remaining = 0;
    }
  }

  // A logical view of the parent after replacing [from, stop). A join
  // inserts either a run of rows or the one or two results from below.
  private static final class Splice {
    private static final int MAX_WINDOW = 4;
    final InnerVectorNode base;
    final InnerVectorNode insert;
    final AbstractVectorNode a;
    final AbstractVectorNode b;
    final int from;
    final int stop;
    final int count;

    Splice(
        InnerVectorNode base,
        int from,
        int stop,
        InnerVectorNode insert,
        AbstractVectorNode firstReplacement,
        AbstractVectorNode secondReplacement,
        int count) {
      this.base = base;
      this.from = from;
      this.stop = stop;
      this.insert = insert;
      this.a = firstReplacement;
      this.b = secondReplacement;
      this.count = count;
    }

    private InnerVectorNode row(int slot) {
      if (slot < from) {
        return (InnerVectorNode) base.content[slot];
      }
      slot -= from;
      if (slot >= count) {
        return (InnerVectorNode) base.content[stop + slot - count];
      }
      if (insert != null) {
        return (InnerVectorNode) insert.content[slot];
      }
      return (InnerVectorNode) (slot == 0 ? a : b);
    }

    private static int weight(InnerVectorNode row) {
      final int last = row.content.length - 1;
      return row.childOffset(last, BITS) + width(row.content[last]);
    }

    private void retain(ClosedRepair<?> out, int start, int end) {
      for (int i = start; i < end; i++) {
        final InnerVectorNode retainedRow = row(i);
        out.child(retainedRow, weight(retainedRow));
      }
    }

    // Only the 33-row root can avoid a level by saving one row.
    // Prefer the first shortest window and never rewrite more than four rows.
    private boolean fitRoot(ClosedRepair<?> out) {
      int windowStart = 0;
      int windowSize = MAX_WINDOW + 1;
      int leaves = 0;
      int left = 0;
      int holes = 0;
      for (int right = 0; right <= MAX; right++) {
        holes += MAX - row(right).content.length;
        while (holes >= MAX) {
          if (right + 1 - left < windowSize) {
            windowStart = left;
            windowSize = right + 1 - left;
            leaves = windowSize * MAX - holes;
          }
          holes -= MAX - row(left++).content.length;
        }
      }
      if (windowSize > MAX_WINDOW) {
        return false;
      }
      out.begin(2 * BITS, MAX);
      retain(out, 0, windowStart);
      pack(out, windowStart, windowSize - 1, leaves);
      retain(out, windowStart + windowSize, MAX + 1);
      return true;
    }

    private void pack(ClosedRepair<?> out, int windowStart, int rowCount, int leaves) {
      final ClosedRepair<?> packed = new ClosedRepair<>();
      int sourceSlot = windowStart;
      int offset = 0;
      for (int i = 0; i < rowCount; i++) {
        int remainingLeaves = Math.min(MAX, leaves - (rowCount - i - 1) * MIN);
        leaves -= remainingLeaves;
        InnerVectorNode sourceRow = row(sourceSlot);
        if (offset == 0 && remainingLeaves == sourceRow.content.length) {
          out.child(sourceRow, weight(sourceRow));
          sourceSlot++;
          continue;
        }
        packed.begin(BITS, remainingLeaves);
        while (remainingLeaves > 0) {
          final int take = Math.min(remainingLeaves, sourceRow.content.length - offset);
          packed.copy(sourceRow, weight(sourceRow), offset, offset + take);
          remainingLeaves -= take;
          offset += take;
          if (offset == sourceRow.content.length) {
            offset = 0;
            sourceSlot++;
            if (remainingLeaves > 0) {
              sourceRow = row(sourceSlot);
            }
          }
        }
        out.child(packed.first, packed.firstSize);
      }
    }
  }

  private void child(AbstractVectorNode node, int size) {
    data[used++] = node;
    total += size;
    // A short final child needs no table. Materialize the implied prefix
    // only on the first non-final child that is not full.
    if (table.length == 0
        && used < data.length
        && size != PersistentRelaxedVector.childCapacity(shift)) {
      table = new int[data.length - 1];
      for (int i = 1; i < used; i++) {
        table[i - 1] = i << shift;
      }
    }
    if (used <= table.length) {
      table[used - 1] = total;
    }
    if (used == data.length) {
      finishBlock();
    }
  }

  private void items(Object[] src, int from, int to) {
    while (from < to) {
      final int count = Math.min(to - from, data.length - used);
      System.arraycopy(src, from, data, used, count);
      used += count;
      from += count;
      if (used == data.length) {
        finishBlock();
      }
    }
  }

  private void item(K value) {
    data[used++] = value;
    if (used == data.length) {
      finishBlock();
    }
  }

  private static int width(AbstractVectorNode node) {
    return node instanceof ContentVectorNode
        ? ((ContentVectorNode) node).content.length
        : ((InnerVectorNode) node).content.length;
  }

  private static int sizeAt(InnerVectorNode parent, int shift, int size, int slot) {
    final int stop = slot + 1 == parent.content.length ? size : parent.childOffset(slot + 1, shift);
    return stop - parent.childOffset(slot, shift);
  }

  // Only a regular node's last child can be short. Move the full run
  // in at most two copies, including when it crosses a split.
  private void fullRun(AbstractVectorNode[] src, int from, int to) {
    while (from < to) {
      final int count = Math.min(to - from, data.length - used);
      System.arraycopy(src, from, data, used, count);
      if (table.length != 0) {
        final int cuts = Math.min(count, table.length - used);
        for (int i = 1; i <= cuts; i++) {
          table[used + i - 1] = total + (i << shift);
        }
      }
      total += count << shift;
      used += count;
      from += count;
      if (used == data.length) {
        finishBlock();
      }
    }
  }

  private void copy(AbstractVectorNode node, int size, int from, int to) {
    if (from == to) {
      return;
    }
    if (shift == 0) {
      items(((ContentVectorNode) node).content, from, to);
    } else {
      final InnerVectorNode parent = (InnerVectorNode) node;
      if (parent.isRegular()) {
        final int full = Math.min(to, parent.content.length - 1);
        fullRun(parent.content, from, full);
        if (to > full) {
          child(parent.content[full], size - parent.childOffset(full, shift));
        }
        return;
      }
      for (int i = from; i < to; i++) {
        child(parent.content[i], sizeAt(parent, shift, size, i));
      }
    }
  }

  // Pay for an extra peer only if the writer can emit one fewer block.
  // Never search beyond the next two neighbors on the retained side.
  private static int peers(int slots, InnerVectorNode parent, int near, int step) {
    final int pair = slots + width(parent.content[near]);
    if (pair <= MAX) {
      return 1;
    }
    final int far = near + step;
    return pair <= 2 * MAX - MIN
            && far >= 0
            && far < parent.content.length
            && pair + width(parent.content[far]) <= 2 * MAX
        ? 2
        : 0;
  }

  private void peer(InnerVectorNode parent, int level, int size, int slot) {
    copy(parent.content[slot], sizeAt(parent, level, size, slot), 0, width(parent.content[slot]));
  }

  // One or two replacement children change size by one in total. Only
  // the cut inside a redistributed pair needs the actual new width.
  private static InnerVectorNode resizeChildren(
      InnerVectorNode parent,
      int level,
      int at,
      AbstractVectorNode first,
      int firstSize,
      AbstractVectorNode second,
      int delta,
      boolean live) {
    final int last = parent.content.length - 1;
    // A structural writer has no capability to transfer a private table.
    // Only borrow from a published tree (the empty sentinel is universal).
    if (at == last && (!live || parent.isRegular())) {
      return parent.replacePreservingCuts(null, at, first);
    } else {
      final AbstractVectorNode[] children = parent.content.clone();
      children[at] = first;
      int[] cuts;
      if (parent.isRegular()) {
        cuts = new int[last];
        for (int i = 0; i < last; i++) {
          cuts[i] = ((i + 1) << level) + (i < at ? 0 : delta);
        }
      } else {
        cuts = parent.cumulativeSizes.clone();
        for (int i = at; i < last; i++) {
          cuts[i] += delta;
        }
      }
      if (second != null) {
        children[at + 1] = second;
        cuts[at] = parent.childOffset(at, level) + firstSize;
      }
      // A full prefix needs no table, even when the last child is short.
      if (delta > 0
          && cuts[last - 1] == (long) last * PersistentRelaxedVector.childCapacity(level)) {
        cuts = InnerVectorNode.EMPTY_INT_ARRAY;
      }
      return InnerVectorNode.withCuts(null, children, cuts);
    }
  }

  // A left donor lends one. A right donor retains the minimum legal suffix.
  private static InnerVectorNode copyPair(
      InnerVectorNode row,
      int slot,
      ContentVectorNode target,
      int index,
      ContentVectorNode donor,
      boolean left,
      boolean live) {
    final Object[] old = donor.content;
    final int take = left ? 1 : old.length - MIN;
    final Object[] kept = new Object[MIN - 1 + take];
    final Object[] rest = new Object[old.length - take];
    final int offset = left ? 1 : 0;
    System.arraycopy(target.content, 0, kept, offset, index);
    System.arraycopy(target.content, index + 1, kept, offset + index, MIN - index - 1);
    if (take == 1) {
      kept[left ? 0 : MIN - 1] = old[left ? rest.length : 0];
    } else {
      System.arraycopy(old, 0, kept, MIN - 1, take);
    }
    System.arraycopy(old, left ? 0 : take, rest, 0, rest.length);
    return resizeChildren(
        row,
        BITS,
        left ? slot - 1 : slot,
        new ContentVectorNode<>(left ? rest : kept),
        left ? rest.length : kept.length,
        new ContentVectorNode<>(left ? kept : rest),
        -1,
        live);
  }

  // Two short adjacent leaves imply that the input row has explicit cuts.
  // Remove their shared cut and move only the following cuts down by one.
  private static InnerVectorNode mergePair(
      InnerVectorNode row, int slot, Object[] target, int index, Object[] donor, boolean left) {
    final int at = left ? slot - 1 : slot;
    final int childCount = row.content.length - 1;
    final int offset = left ? donor.length : 0;
    final Object[] merged = new Object[MIN - 1 + donor.length];
    System.arraycopy(target, 0, merged, offset, index);
    System.arraycopy(target, index + 1, merged, offset + index, MIN - index - 1);
    System.arraycopy(donor, 0, merged, left ? 0 : MIN - 1, donor.length);
    final AbstractVectorNode[] children = new AbstractVectorNode[childCount];
    System.arraycopy(row.content, 0, children, 0, at);
    children[at] = new ContentVectorNode<>(merged);
    System.arraycopy(row.content, at + 2, children, at + 1, childCount - at - 1);
    final int[] old = row.cumulativeSizes;
    final int lastBase = at == childCount - 1 ? old[childCount - 2] : old[childCount - 1] - 1;
    int[] cuts = InnerVectorNode.EMPTY_INT_ARRAY;
    if (lastBase != (childCount - 1) * MAX) {
      cuts = new int[childCount - 1];
      System.arraycopy(old, 0, cuts, 0, at);
      for (int i = at; i < cuts.length; i++) {
        cuts[i] = old[i + 1] - 1;
      }
    }
    return InnerVectorNode.withCuts(null, children, cuts);
  }

  // Rebuild on the way back. A split, cascading merge or full-row
  // compaction returns null before allocating; walk handles the fallback.
  private static InnerVectorNode stable(
      InnerVectorNode parent, int level, int index, boolean live, boolean insert, Object value) {
    final int at = parent.locateChild(index, level);
    final int local = index - parent.childOffset(at, level);
    final AbstractVectorNode child = parent.content[at];
    AbstractVectorNode next;
    if (level > BITS) {
      next = stable((InnerVectorNode) child, level - BITS, local, live, insert, value);
      if (next == null) {
        return null;
      }
    } else if (insert) {
      final Object[] old = ((ContentVectorNode) child).content;
      if (old.length == MAX) {
        return null;
      }
      final Object[] items = new Object[old.length + 1];
      System.arraycopy(old, 0, items, 0, local);
      items[local] = value;
      System.arraycopy(old, local, items, local + 1, old.length - local);
      next = new ContentVectorNode<>(items);
    } else {
      if (!parent.isRegular() && compactLeaves(parent.content.length, Splice.weight(parent) - 1)) {
        return null;
      }
      final ContentVectorNode leaf = (ContentVectorNode) child;
      if (leaf.content.length == MIN) {
        final boolean left = at == parent.content.length - 1;
        final ContentVectorNode donor = (ContentVectorNode) parent.content[left ? at - 1 : at + 1];
        if (donor.content.length <= MIN + 1) {
          if (parent.content.length <= MIN) {
            return null;
          }
          return mergePair(parent, at, leaf.content, local, donor.content, left);
        }
        return copyPair(parent, at, leaf, local, donor, left, live);
      }
      next = new ContentVectorNode<>(RelaxedRebalance.copyWithout(leaf.content, local));
    }
    return resizeChildren(parent, level, at, next, 0, null, insert ? 1 : -1, live);
  }

  // Mandatory underflow repair never waits. Only rewrite the entire
  // row when we can reclaim at least three slots and fill every leaf.
  private static boolean compactLeaves(int slots, int weight) {
    return weight % MAX == 0 && sparse(slots, weight);
  }

  private static boolean sparse(int slots, int weight) {
    return weight <= (slots - SLACK - 1) * MAX;
  }

  // Stream all but the deleted item into full leaves, reusing intact runs.
  private void packLeaves(InnerVectorNode row, int index, int count) {
    int from = 0;
    int pos = 0;
    for (int i = 0; i < count; i++) {
      final ContentVectorNode leaf = (ContentVectorNode) row.content[from];
      if (pos == 0 && leaf.content.length == MAX && (index < 0 || index >= MAX)) {
        child(leaf, MAX);
        from++;
        index -= MAX;
        continue;
      }
      final Object[] items = new Object[MAX];
      for (int written = 0; written < MAX; ) {
        final Object[] src = ((ContentVectorNode) row.content[from]).content;
        if (index == 0) {
          index--;
          pos++;
        } else {
          int take = Math.min(MAX - written, src.length - pos);
          if (index > 0) {
            take = Math.min(take, index);
          }
          System.arraycopy(src, pos, items, written, take);
          written += take;
          index -= take;
          pos += take;
        }
        if (pos == src.length) {
          pos = 0;
          from++;
        }
      }
      child(new ContentVectorNode<>(items), MAX);
    }
  }

  // At the meeting level join the two roots' slots, or insert/delete
  // a single item. Above it replace the child range returned by recursion.
  private void walk(
      AbstractVectorNode node,
      int nodeShift,
      int size,
      int index,
      int delta,
      AbstractVectorNode other,
      int meetingShift,
      boolean otherOnLeft,
      K value,
      Object[] bridge,
      InnerVectorNode parent,
      int parentSize,
      int slot) {
    final int slotCount = width(node);
    int replaceFrom;
    int replaceTo;
    int replacementCount;
    final boolean inserting = mode.inserts();
    final boolean shrinking = mode.deletes();
    final boolean joining = mode == Mode.JOIN;
    final boolean compact = inserting || joining || mode == Mode.FLUSH;
    final boolean pack = shrinking && nodeShift == BITS && compactLeaves(slotCount, size - 1);
    if (pack) {
      replaceFrom = 0;
      replaceTo = slotCount;
      replacementCount = (size - 1) / MAX;
    } else if (bridge != null && nodeShift == 2 * BITS) {
      // The buffer and full incoming row occupy 33 slots. Absorb the last
      // row precisely when the combined run still fits in two.
      final InnerVectorNode last =
          (InnerVectorNode) ((InnerVectorNode) node).content[slotCount - 1];
      final int keep = width(last) == MAX ? 0 : width(last);
      replaceFrom = keep == 0 ? slotCount : slotCount - 1;
      replaceTo = slotCount;
      replacementCount = 2;
      begin(BITS, keep + MAX + 1);
      if (keep != 0) {
        copy(last, Splice.weight(last), 0, keep);
      }
      emitRun(bridge, (InnerVectorNode) other);
    } else if (nodeShift > meetingShift) {
      final InnerVectorNode inner = (InnerVectorNode) node;
      final int childSlot =
          other != null ? (otherOnLeft ? 0 : slotCount - 1) : inner.locateChild(index, nodeShift);
      walk(
          inner.content[childSlot],
          nodeShift - BITS,
          sizeAt(inner, nodeShift, size, childSlot),
          index - inner.childOffset(childSlot, nodeShift),
          delta,
          other,
          meetingShift,
          otherOnLeft,
          value,
          bridge,
          inner,
          size,
          childSlot);
      replaceFrom = start;
      replaceTo = end;
      replacementCount = second == null ? 1 : 2;
    } else if (other != null) {
      replaceFrom = otherOnLeft ? 0 : slotCount;
      replaceTo = replaceFrom;
      replacementCount = width(other);
    } else {
      replaceFrom = index;
      replaceTo = delta < 0 ? replaceFrom + 1 : replaceFrom;
      replacementCount = delta > 0 ? 1 : 0;
    }

    final AbstractVectorNode firstReplacement = first;
    final AbstractVectorNode secondReplacement = second;
    final int firstReplacementSize = firstSize;
    int resultSlots = slotCount - (replaceTo - replaceFrom) + replacementCount;
    start = slot;
    end = slot + 1;

    if (shrinking
        && nodeShift == 2 * BITS
        && size - 1 <= (resultSlots - SLACK - 1) * MAX * MAX
        && (parent == null || resultSlots > MIN)) {
      final Splice rows =
          new Splice(
              (InnerVectorNode) node,
              replaceFrom,
              replaceTo,
              null,
              firstReplacement,
              secondReplacement,
              replacementCount);
      int leaves = 0;
      for (int i = 0; i < resultSlots; i++) {
        leaves += rows.row(i).content.length;
      }
      if (sparse(resultSlots, leaves)) {
        final int target = Math.max(parent == null ? 2 : MIN, (leaves + MAX - 1) / MAX);
        begin(nodeShift, target);
        rows.pack(this, 0, target, leaves);
        return;
      }
    }

    if ((shrinking || inserting)
        && nodeShift > meetingShift
        && slotCount > 1
        && resultSlots == slotCount) {
      first =
          resizeChildren(
              (InnerVectorNode) node,
              nodeShift,
              replaceFrom,
              firstReplacement,
              firstReplacementSize,
              secondReplacement,
              delta,
              mode.builderEdit());
      second = null;
      firstSize = size + delta;
      return;
    }
    if (joining
        && nodeShift == BITS
        && resultSlots == MAX
        && slot > 0
        && end == parent.content.length
        && width(parent.content[slot - 1]) < MAX) {
      // Fill the penultimate row before the final one so a previously
      // regular prefix needs no table after a split and rejoin.
      resultSlots += width(parent.content[--start]);
    } else if (parent != null
        && (resultSlots < MIN || (compact && resultSlots > MAX && resultSlots <= 2 * MAX - MIN))) {
      int near = end < parent.content.length ? end : slot - 1;
      if (inserting
          && slot > 0
          && near > slot
          && width(parent.content[slot - 1]) < width(parent.content[near])) {
        near = slot - 1;
      }
      final int combined = resultSlots + width(parent.content[near]);
      if (combined <= 2 * MAX) {
        start = Math.min(slot, near);
        end = start + 2;
        resultSlots = combined;
      }
    }
    if (end - start == 1) {
      if (other != null && nodeShift == meetingShift && nodeShift > 0) {
        final InnerVectorNode leftInner = (InnerVectorNode) (otherOnLeft ? other : node);
        final InnerVectorNode rightInner = (InnerVectorNode) (otherOnLeft ? node : other);
        final int leftSize = otherOnLeft ? delta : size;
        if (leftInner.isRegular()
            && rightInner.isRegular()
            && leftSize
                == (long) leftInner.content.length
                    * PersistentRelaxedVector.childCapacity(nodeShift)) {
          regularPair(leftInner, rightInner, nodeShift, leftSize, size + delta, resultSlots);
          return;
        }
      }
      if (other != null && nodeShift == 0 && resultSlots == 2 * MAX) {
        first = otherOnLeft ? other : node;
        second = otherOnLeft ? node : other;
        firstSize = MAX;
        return;
      }
      if (nodeShift > meetingShift
          && !otherOnLeft
          && replaceFrom == slotCount - 1
          && resultSlots <= MAX
          && (secondReplacement == null
              || firstReplacementSize == PersistentRelaxedVector.childCapacity(nodeShift))
          && ((InnerVectorNode) node).isRegular()) {
        // All retained children and any new non-final child are full.
        final AbstractVectorNode[] children =
            Arrays.copyOf(((InnerVectorNode) node).content, resultSlots);
        children[replaceFrom] = firstReplacement;
        if (secondReplacement != null) {
          children[replaceFrom + 1] = secondReplacement;
        }
        first = new InnerVectorNode<>(children, InnerVectorNode.EMPTY_INT_ARRAY);
        firstSize = size + delta;
        second = null;
        return;
      }
    }
    if (resultSlots == 0) {
      first = PersistentRelaxedVector.EMPTY_NODE;
      second = null;
      return;
    }
    if (parent == null && nodeShift > meetingShift && resultSlots == 1) {
      // The sole remaining child is already a legal root.
      first = firstReplacement;
      second = null;
      rootShift -= BITS;
      return;
    }
    if (joining && parent == null && nodeShift == 2 * BITS && resultSlots == MAX + 1) {
      final Splice rows =
          new Splice(
              (InnerVectorNode) node,
              replaceFrom,
              replaceTo,
              nodeShift == meetingShift ? (InnerVectorNode) other : null,
              firstReplacement,
              secondReplacement,
              replacementCount);
      if (rows.fitRoot(this)) {
        return;
      }
    }
    // On repeated flushes keep the spare room on the growing edge.
    begin(nodeShift, resultSlots, otherOnLeft && !joining);
    for (int i = start; i < slot; i++) {
      peer(parent, nodeShift + BITS, parentSize, i);
    }
    copy(node, size, 0, replaceFrom);
    if (pack) {
      packLeaves((InnerVectorNode) node, index, replacementCount);
    } else if (nodeShift > meetingShift) {
      child(firstReplacement, firstReplacementSize);
      if (secondReplacement != null) {
        int replacedSize = 0;
        for (int i = replaceFrom; i < replaceTo; i++) {
          replacedSize += sizeAt((InnerVectorNode) node, nodeShift, size, i);
        }
        child(secondReplacement, replacedSize + delta - firstReplacementSize);
      }
    } else if (other != null) {
      copy(other, delta, 0, replacementCount);
    } else if (replacementCount != 0) {
      item(value);
    }
    copy(node, size, replaceTo, slotCount);
    for (int i = slot + 1; i < end; i++) {
      peer(parent, nodeShift + BITS, parentSize, i);
    }
  }

  // The left operand is completely full, including its last child.
  // Both slices of the concatenated run can use the regular sentinel.
  private void regularPair(
      InnerVectorNode left, InnerVectorNode right, int level, int leftSize, int size, int slots) {
    final int pivot = slots <= MAX ? slots : Math.min(MAX, slots - MIN);
    final int leftSlots = left.content.length;
    if (pivot == leftSlots) {
      first = left;
      second = right;
      firstSize = leftSize;
      return;
    }
    final AbstractVectorNode[] firstChildren = Arrays.copyOf(left.content, pivot);
    if (pivot > leftSlots) {
      System.arraycopy(right.content, 0, firstChildren, leftSlots, pivot - leftSlots);
    }
    first = new InnerVectorNode<>(firstChildren, InnerVectorNode.EMPTY_INT_ARRAY);
    if (pivot == slots) {
      second = null;
      firstSize = size;
      return;
    }
    final AbstractVectorNode[] secondChildren = new AbstractVectorNode[slots - pivot];
    if (pivot < leftSlots) {
      System.arraycopy(left.content, pivot, secondChildren, 0, leftSlots - pivot);
    }
    final int skip = Math.max(0, pivot - leftSlots);
    System.arraycopy(
        right.content,
        skip,
        secondChildren,
        Math.max(0, leftSlots - pivot),
        right.content.length - skip);
    second = new InnerVectorNode<>(secondChildren, InnerVectorNode.EMPTY_INT_ARRAY);
    firstSize = pivot << level;
  }

  private void close() {
    if (second != null) {
      rootShift += BITS;
      final int[] ends =
          firstSize == PersistentRelaxedVector.childCapacity(rootShift)
              ? InnerVectorNode.EMPTY_INT_ARRAY
              : new int[] {firstSize};
      first = InnerVectorNode.withCuts(null, new AbstractVectorNode[] {first, second}, ends);
      second = null;
    }
  }

  private void join(
      AbstractVectorNode leftRoot,
      int leftShift,
      int leftSize,
      AbstractVectorNode rightRoot,
      int rightShift,
      int rightSize) {
    if (leftSize == 0 || rightSize == 0) {
      first = leftSize == 0 ? rightRoot : leftRoot;
      rootShift = leftSize == 0 ? rightShift : leftShift;
      return;
    }
    rootShift = Math.max(leftShift, rightShift);
    if (leftShift == rightShift && leftShift > 0) {
      final InnerVectorNode leftInner = (InnerVectorNode) leftRoot;
      final InnerVectorNode rightInner = (InnerVectorNode) rightRoot;
      final int childCount = leftInner.content.length + rightInner.content.length;
      if (childCount <= MAX
          && leftInner.isRegular()
          && rightInner.isRegular()
          && leftSize
              == (long) leftInner.content.length
                  * PersistentRelaxedVector.childCapacity(leftShift)) {
        final AbstractVectorNode[] children = Arrays.copyOf(leftInner.content, childCount);
        System.arraycopy(
            rightInner.content, 0, children, leftInner.content.length, rightInner.content.length);
        first = new InnerVectorNode<>(children, InnerVectorNode.EMPTY_INT_ARRAY);
        second = null;
        return;
      }
    }
    if (leftShift <= rightShift) {
      walk(
          rightRoot,
          rightShift,
          rightSize,
          0,
          leftSize,
          leftRoot,
          leftShift,
          true,
          null,
          null,
          null,
          0,
          0);
    } else {
      walk(
          leftRoot,
          leftShift,
          leftSize,
          leftSize - 1,
          rightSize,
          rightRoot,
          rightShift,
          false,
          null,
          null,
          null,
          0,
          0);
    }
    close();
  }

  private static int middle(PersistentRelaxedVector<?> vector) {
    return vector.length - vector.head.length - vector.tail.length;
  }

  private static Object[] buffer(Object[] prefix, Object[] middle, Object[] suffix) {
    final int length = prefix.length + middle.length + suffix.length;
    if (length == prefix.length) {
      return prefix;
    }
    if (length == middle.length) {
      return middle;
    }
    if (length == suffix.length) {
      return suffix;
    }
    final Object[] out = new Object[length];
    System.arraycopy(prefix, 0, out, 0, prefix.length);
    System.arraycopy(middle, 0, out, prefix.length, middle.length);
    System.arraycopy(suffix, 0, out, prefix.length + middle.length, suffix.length);
    return out;
  }

  static <K> PersistentRelaxedVector<K> concat(
      PersistentRelaxedVector<K> left, PersistentRelaxedVector<K> right, int length) {
    final int seam = left.tail.length + right.head.length;
    if (middle(left) == 0
        && left.length + right.head.length <= MAX
        && !(seam == MAX && right.head.length > 0 && middle(right) > 0)) {
      return new PersistentRelaxedVector<>(
          buffer(left.head, left.tail, right.head), right.root, right.shift, length, right.tail);
    }
    if (middle(right) == 0 && left.tail.length + right.length <= MAX) {
      return new PersistentRelaxedVector<>(
          left.head, left.root, left.shift, length, buffer(left.tail, right.head, right.tail));
    }
    final ClosedRepair<K> repair = new ClosedRepair<>(Mode.JOIN);
    // An aligned prefix needs no reblocking or new outer buffer.
    if (left.length <= PACKET
        && left.head.length == 0
        && (seam == 0 || seam == MAX)
        && middle(right) > 0) {
      return repair.joinTrees(left, right, length, false);
    }
    // A buffer-only operand belongs on its own side, even if both fit
    // the packet limit. Never repack the opposite outer buffer.
    if (middle(left) == 0) {
      return repair.boundary(left, right, true, length);
    }
    if (middle(right) == 0) {
      return repair.boundary(left, right, false, length);
    }
    final PersistentRelaxedVector<K> out = repair.fused(left, right, length);
    if (out != null) {
      return out;
    }
    if (right.length <= PACKET && right.length < left.length) {
      return repair.boundary(left, right, false, length);
    }
    if (left.length <= PACKET) {
      return repair.boundary(left, right, true, length);
    }
    return repair.joinTrees(left, right, length, left.shift > right.shift);
  }

  // A row with room for one more leaf stays at its current height.
  private void prependRun(Object[] seam, InnerVectorNode parent) {
    final int seamSize = seam.length;
    final int childCount = parent.content.length;
    if (seamSize == MAX && childCount < MAX) {
      final AbstractVectorNode[] out = new AbstractVectorNode[childCount + 1];
      out[0] = new ContentVectorNode<>(seam);
      System.arraycopy(parent.content, 0, out, 1, childCount);
      first = new InnerVectorNode<>(out, InnerVectorNode.EMPTY_INT_ARRAY);
      rootShift = BITS;
      return;
    }
    rootShift = BITS;
    begin(BITS, childCount + 1);
    emitRun(seam, parent);
  }

  // A half-full buffer is already a legal leaf. Otherwise split
  // the first incoming leaf evenly and prepend the buffer to its first half.
  private void emitRun(Object[] seam, InnerVectorNode parent) {
    final int seamSize = seam.length;
    final int childCount = parent.content.length;
    if (seamSize >= MIN) {
      child(new ContentVectorNode<>(seam), seamSize);
      fullRun(parent.content, 0, childCount);
      return;
    }
    final Object[] edge = ((ContentVectorNode) parent.content[0]).content;
    final int pivot = seamSize + MAX - MIN;
    final Object[] firstLeaf = Arrays.copyOf(seam, pivot, Object[].class);
    System.arraycopy(edge, 0, firstLeaf, seamSize, pivot - seamSize);
    child(new ContentVectorNode<>(firstLeaf), pivot);
    child(new ContentVectorNode<>(Arrays.copyOfRange(edge, pivot - seamSize, MAX)), MIN);
    fullRun(parent.content, 1, childCount);
  }

  private static boolean fullRun(PersistentRelaxedVector<?> vector) {
    if (vector.shift != BITS) {
      return false;
    }
    final InnerVectorNode root = (InnerVectorNode) vector.root;
    return root.isRegular() && middle(vector) == root.content.length * MAX;
  }

  private PersistentRelaxedVector<K> fused(
      PersistentRelaxedVector<K> left, PersistentRelaxedVector<K> right, int length) {
    if (left.length > PACKET && left.tail.length > 0 && right.head.length == 0) {
      final boolean packet = right.length <= PACKET;
      if ((packet ? left.tail.length == MAX && right.tail.length > 0 : left.shift > right.shift)
          && fullRun(right)) {
        final int added = left.tail.length + middle(right);
        // A full row cannot be a packet, so the left tree is taller.
        if (width(right.root) == MAX) {
          rootShift = left.shift;
          walk(
              left.root,
              left.shift,
              middle(left),
              middle(left) - 1,
              added,
              right.root,
              BITS,
              false,
              null,
              left.tail,
              null,
              0,
              0);
          close();
        } else {
          prependRun(left.tail, (InnerVectorNode) right.root);
          join(left.root, left.shift, middle(left), first, rootShift, added);
        }
        return new PersistentRelaxedVector<>(left.head, first, rootShift, length, right.tail);
      }
      if (!packet && left.shift <= right.shift && left.tail.length == MAX && fullRun(left)) {
        final InnerVectorNode root = (InnerVectorNode) left.root;
        final int childCount = root.content.length;
        if (childCount < MAX) {
          final AbstractVectorNode[] children = Arrays.copyOf(root.content, childCount + 1);
          children[childCount] = new ContentVectorNode<>(left.tail);
          join(
              new InnerVectorNode<>(children, InnerVectorNode.EMPTY_INT_ARRAY),
              BITS,
              (childCount + 1) * MAX,
              right.root,
              right.shift,
              middle(right));
          return new PersistentRelaxedVector<>(left.head, first, rootShift, length, right.tail);
        }
      }
    }
    // concat handles aligned prefixes first. For a partial tail, keep as many
    // elements in the head as in the tail and copy two slices per leaf.
    if (left.length <= PACKET
        && left.length <= right.length
        && left.head.length == 0
        && right.head.length == 0
        && left.tail.length > 0
        && fullRun(left)) {
      final InnerVectorNode root = (InnerVectorNode) left.root;
      final int childCount = root.content.length;
      final int tailSize = left.tail.length;
      final AbstractVectorNode[] children = new AbstractVectorNode[childCount];
      Object[] src = ((ContentVectorNode) root.content[0]).content;
      final Object[] head = Arrays.copyOf(src, tailSize);
      for (int i = 0; i < childCount; i++) {
        final Object[] next =
            i + 1 == childCount ? left.tail : ((ContentVectorNode) root.content[i + 1]).content;
        final Object[] items = new Object[MAX];
        System.arraycopy(src, tailSize, items, 0, MAX - tailSize);
        System.arraycopy(next, 0, items, MAX - tailSize, tailSize);
        children[i] = new ContentVectorNode<>(items);
        src = next;
      }
      join(
          new InnerVectorNode<>(children, InnerVectorNode.EMPTY_INT_ARRAY),
          BITS,
          childCount * MAX,
          right.root,
          right.shift,
          middle(right));
      return new PersistentRelaxedVector<>(head, first, rootShift, length, right.tail);
    }
    return null;
  }

  // Copy one output block directly from the short operand and the adjacent
  // buffer. Whole arrays can be borrowed because both inputs are immutable.
  private static Object[] block(
      PersistentRelaxedVector<?> small, Object[] extra, boolean left, int pos, int count) {
    final int start = left ? 0 : extra.length;
    final int tree = start + small.head.length;
    final int tail = start + small.length - small.tail.length;
    Object[] out = null;
    int used = 0;
    while (used < count) {
      Object[] src;
      int offset;
      if (pos < start || pos >= start + small.length) {
        src = extra;
        offset = left ? pos - small.length : pos;
      } else if (pos < tree) {
        src = small.head;
        offset = pos - start;
      } else if (pos >= tail) {
        src = small.tail;
        offset = pos - tail;
      } else {
        // A half-full tree at height two already weighs at least 512.
        AbstractVectorNode node = small.root;
        offset = pos - tree;
        if (small.shift != 0) {
          final InnerVectorNode inner = (InnerVectorNode) node;
          final int slot = inner.locateChild(offset, BITS);
          offset -= inner.childOffset(slot, BITS);
          node = inner.content[slot];
        }
        src = ((ContentVectorNode) node).content;
      }
      if (used == 0 && offset == 0 && src.length == count) {
        return src;
      }
      if (out == null) {
        out = new Object[count];
      }
      final int copied = Math.min(count - used, src.length - offset);
      System.arraycopy(src, offset, out, used, copied);
      used += copied;
      pos += copied;
    }
    return out;
  }

  private PersistentRelaxedVector<K> boundary(
      PersistentRelaxedVector<K> left,
      PersistentRelaxedVector<K> right,
      boolean smallOnLeft,
      int length) {
    final PersistentRelaxedVector<K> small = smallOnLeft ? left : right;
    final Object[] extra = smallOnLeft ? right.head : left.tail;
    final int combinedSize = small.length + extra.length;
    final int outer = 1 + (combinedSize - 1) % MAX;
    final int size = combinedSize - outer;
    final Object[] buffer = block(small, extra, smallOnLeft, smallOnLeft ? 0 : size, outer);
    if (size == 0) {
      return smallOnLeft
          ? new PersistentRelaxedVector<>(buffer, right.root, right.shift, length, right.tail)
          : new PersistentRelaxedVector<>(left.head, left.root, left.shift, length, buffer);
    }
    final int pos = smallOnLeft ? outer : 0;
    final int count = size / MAX;
    if (count == 1) {
      final Object[] leaf = block(small, extra, smallOnLeft, pos, size);
      final PersistentRelaxedVector<K> extended =
          extendRow(smallOnLeft ? right : left, smallOnLeft, leaf, buffer, length);
      if (extended != null) {
        return extended;
      }
      first = new ContentVectorNode<>(leaf);
    } else {
      final AbstractVectorNode[] children = new AbstractVectorNode[count];
      for (int i = 0; i < count; i++) {
        children[i] = new ContentVectorNode<>(block(small, extra, smallOnLeft, pos + i * MAX, MAX));
      }
      first = new InnerVectorNode<>(children, InnerVectorNode.EMPTY_INT_ARRAY);
      rootShift = BITS;
    }
    if (smallOnLeft) {
      join(first, rootShift, size, right.root, right.shift, middle(right));
    } else {
      join(left.root, left.shift, middle(left), first, rootShift, size);
    }
    return new PersistentRelaxedVector<>(
        smallOnLeft ? buffer : left.head,
        first,
        rootShift,
        length,
        smallOnLeft ? right.tail : buffer);
  }

  private PersistentRelaxedVector<K> joinTrees(
      PersistentRelaxedVector<K> left,
      PersistentRelaxedVector<K> right,
      int length,
      boolean rightFirst) {
    final int center = left.tail.length + right.head.length;
    if (center == 0) {
      first = left.root;
      rootShift = left.shift;
    } else {
      if (left.tail.length == 0 || right.head.length == 0) {
        first = new ContentVectorNode<>(left.tail.length == 0 ? right.head : left.tail);
      } else {
        begin(0, center);
        items(left.tail, 0, left.tail.length);
        items(right.head, 0, right.head.length);
        close();
      }
      // Attaching the seam to the shorter tree avoids a second deep descent.
      if (rightFirst) {
        join(first, rootShift, center, right.root, right.shift, middle(right));
        join(left.root, left.shift, middle(left), first, rootShift, center + middle(right));
        return new PersistentRelaxedVector<>(left.head, first, rootShift, length, right.tail);
      }
      join(left.root, left.shift, middle(left), first, rootShift, center);
    }
    join(first, rootShift, middle(left) + center, right.root, right.shift, middle(right));
    return new PersistentRelaxedVector<>(left.head, first, rootShift, length, right.tail);
  }

  static <K> PersistentRelaxedVector<K> edit(
      PersistentRelaxedVector<K> vector, int index, boolean insert, K value) {
    final int remove = insert ? 0 : 1;
    final int treeStart = vector.head.length;
    final int treeEnd = vector.length - vector.tail.length;
    if (!insert
        && treeEnd > treeStart
        && (index == 0 && treeStart == 0
            || index == vector.length - 1 && vector.tail.length == 0)) {
      final boolean left = index == 0;
      final ClosedRepair<K> repair = new ClosedRepair<>();
      final Object[] leaf = repair.pop(vector.root, vector.shift, treeEnd - treeStart, left);
      final Object[] buffer =
          left ? Arrays.copyOfRange(leaf, 1, leaf.length) : Arrays.copyOf(leaf, leaf.length - 1);
      return new PersistentRelaxedVector<>(
          left ? buffer : vector.head,
          repair.first,
          repair.rootShift,
          vector.length - 1,
          left ? vector.tail : buffer);
    }
    if (index >= treeStart && index < treeEnd) {
      final int before = index - treeStart + remove;
      final int after = treeEnd - index;
      final boolean left = before <= after;
      final Object[] old = left ? vector.head : vector.tail;
      final int distance = EdgeTransfer.distance(left, insert, old.length, before, after);
      if (distance >= 0 && vector.shift != 0) {
        final Object carry = insert ? value : old[left ? old.length - 1 : 0];
        final EdgeTransfer<K> edit = new EdgeTransfer<>(left, insert, null, carry);
        final AbstractVectorNode<K> root = edit.shift(vector.root, vector.shift, distance);
        if (root == null) {
          throw new AssertionError("short row on closed tree");
        }
        final int delta = insert ? 1 : -1;
        final Object[] newBuffer = new Object[old.length + delta];
        System.arraycopy(
            old,
            !left && !insert ? 1 : 0,
            newBuffer,
            !left && insert ? 1 : 0,
            Math.min(old.length, newBuffer.length));
        if (insert) {
          newBuffer[left ? old.length : 0] = edit.carry;
        }
        return new PersistentRelaxedVector<>(
            left ? newBuffer : vector.head,
            root,
            vector.shift,
            vector.length + delta,
            left ? vector.tail : newBuffer);
      }
      if (vector.shift > 0) {
        final InnerVectorNode root =
            stable(
                (InnerVectorNode) vector.root,
                vector.shift,
                index - treeStart,
                false,
                insert,
                value);
        if (root != null) {
          return new PersistentRelaxedVector<>(
              vector.head, root, vector.shift, vector.length + (insert ? 1 : -1), vector.tail);
        }
      }
      final ClosedRepair<K> repair = new ClosedRepair<>(insert ? Mode.INSERT : Mode.DELETE);
      repair.editTree(vector.root, vector.shift, treeEnd - treeStart, index - treeStart, value);
      return new PersistentRelaxedVector<>(
          vector.head,
          repair.first,
          repair.rootShift,
          vector.length + (insert ? 1 : -1),
          vector.tail);
    }
    return end(
        vector,
        index < treeStart,
        index < treeStart ? index : index - treeEnd,
        remove,
        value,
        insert);
  }

  private void editTree(AbstractVectorNode<K> root, int level, int size, int index, K value) {
    final int delta = mode.inserts() ? 1 : -1;
    rootShift = level;
    walk(root, level, size, index, delta, null, 0, false, value, null, null, 0, 0);
    close();
  }

  static <T> ShiftRoot<T> edit(
      AbstractVectorNode<T> root, int shift, int size, int index, boolean insert, T value) {
    if (shift > 0) {
      final InnerVectorNode same =
          stable((InnerVectorNode) root, shift, index, true, insert, value);
      if (same != null) {
        return new ShiftRoot<>(same, shift);
      }
    }
    final ClosedRepair<T> repair =
        new ClosedRepair<>(insert ? Mode.BUILDER_INSERT : Mode.BUILDER_DELETE);
    repair.editTree(root, shift, size, index, value);
    return new ShiftRoot<>(repair.first, repair.rootShift);
  }

  /**
   * Repairs the outer path at the given end of a builder's tree, such as its pending edge. Returns
   * a tree with a repaired path if a non-root node on the path is short, and otherwise the given
   * tree. It writes no node of the given tree.
   */
  static <T> ShiftRoot<T> seal(AbstractVectorNode<T> root, int shift, int size, boolean right) {
    AbstractVectorNode node = root;
    for (int level = shift; level > 0; level -= BITS) {
      final AbstractVectorNode[] children = ((InnerVectorNode) node).content;
      node = children[right ? children.length - 1 : 0];
      if (width(node) < MIN) {
        final ClosedRepair<T> repair = new ClosedRepair<>(Mode.SEAL);
        repair.trim(root, shift, size, right ? size - 1 : 0, right, null, 0, 0);
        return new ShiftRoot<>(repair.first, repair.rootShift);
      }
    }
    return new ShiftRoot<>(root, shift);
  }

  // A reserve is already a whole block. Pass it straight back if the
  // retained fragment can stand on its own, without entries from the reserve.
  private void retain(boolean prefix, AbstractVectorNode reserve, int reserveSize) {
    if (prefix) {
      second = first;
      first = reserve;
      firstSize = reserveSize;
    } else {
      second = reserve;
    }
  }

  // Return the weight of the extra peer consumed from the parent, or zero.
  private int trim(
      AbstractVectorNode node,
      int level,
      int size,
      int index,
      boolean prefix,
      InnerVectorNode parent,
      int parentSize,
      int near) {
    final boolean root = parent == null;
    final boolean openEdge = mode == Mode.SEAL;
    AbstractVectorNode reserve = root ? null : parent.content[near];
    final int reserveSize = root ? 0 : sizeAt(parent, level + BITS, parentSize, near);
    final int kept = prefix ? index + 1 : size - index;
    if (kept == size && (!openEdge || (level == 0 && size >= MIN))) {
      first = node;
      firstSize = size;
      second = null;
      if (root) {
        rootShift = level;
      } else {
        retain(prefix, reserve, reserveSize);
      }
      return 0;
    }
    AbstractVectorNode side = node;
    int sideSize = size;
    int from = prefix ? 0 : index;
    int to = prefix ? index + 1 : size;
    int returned = 0;
    int childTotal = 0;
    // A single, sound leaf needs no help. Leave the reserve available
    // for the short row instead of consuming it during descent.
    if (openEdge && level == BITS && width(node) == 1 && size >= MIN) {
      from = 0;
      to = 0;
      first = ((InnerVectorNode) node).content[0];
      firstSize = size;
      childTotal = size;
      second = null;
      returned = 1;
    } else if (level != 0) {
      final InnerVectorNode inner = (InnerVectorNode) node;
      final int at = inner.locateChild(index, level);
      final int below = sizeAt(inner, level, size, at);
      final int local = index - inner.childOffset(at, level);
      childTotal = prefix ? local + 1 : below - local;
      if (!openEdge && childTotal == below && inner.isRegular()) {
        final int lo = prefix ? 0 : at;
        final int hi = prefix ? at + 1 : inner.content.length;
        if (root || hi - lo >= MIN) {
          final boolean promote = root && hi - lo == 1;
          first =
              promote
                  ? inner.content[at]
                  : new InnerVectorNode<>(
                      Arrays.copyOfRange(inner.content, lo, hi), InnerVectorNode.EMPTY_INT_ARRAY);
          second = null;
          firstSize = kept;
          if (root) {
            rootShift = promote ? level - BITS : level;
          } else {
            retain(prefix, reserve, reserveSize);
          }
          return 0;
        }
      }
      from = prefix ? 0 : at + 1;
      to = prefix ? at : width(node);
      if (from == to) {
        if (root) {
          trim(inner.content[at], level - BITS, below, local, prefix, null, 0, 0);
          return 0;
        }
        // No child of this parent can help below. Use the children of the reserve now.
        side = reserve;
        sideSize = reserveSize;
        from = 0;
        to = width(side);
        reserve = null;
      }
      final int sibling = prefix ? --to : from++;
      final InnerVectorNode siblings = (InnerVectorNode) side;
      final int extra =
          trim(inner.content[at], level - BITS, below, local, prefix, siblings, sideSize, sibling);
      returned = second == null ? 1 : 2;
      childTotal += sizeAt(siblings, level, sideSize, sibling) + extra;
      if (extra != 0) {
        if (prefix) {
          to--;
        } else {
          from++;
        }
      }
    }

    final int count = to - from + returned;
    if (root) {
      if (level != 0 && count == 1) {
        rootShift = level - BITS;
        return 0;
      }
      rootShift = level;
    }
    final AbstractVectorNode firstReplacement = first;
    final AbstractVectorNode secondReplacement = second;
    final int firstReplacementSize = firstSize;
    final int step = prefix ? -1 : 1;
    // On a seal the short row already needs a sibling. If the
    // adjacent pair cannot fit in one row, try three into two. This
    // keeps a succession of half-empty rows out of the closed prefix.
    final boolean closeRow = openEdge && level == BITS && count < MIN;
    final int take = closeRow && reserve != null ? peers(count, parent, near, step) : 0;
    final boolean borrow = reserve != null && count < MIN;
    final int far = near + step;
    begin(
        level,
        count + (borrow ? width(reserve) : 0) + (take == 2 ? width(parent.content[far]) : 0),
        closeRow && !prefix);
    if (take == 2 && prefix) {
      peer(parent, level + BITS, parentSize, far);
    }
    if (borrow && prefix) {
      copy(reserve, reserveSize, 0, width(reserve));
    }
    if (prefix || level == 0) {
      copy(side, sideSize, from, to);
    }
    if (level != 0) {
      child(firstReplacement, firstReplacementSize);
      if (secondReplacement != null) {
        child(secondReplacement, childTotal - firstReplacementSize);
      }
      if (!prefix) {
        copy(side, sideSize, from, to);
      }
    }
    if (borrow && !prefix) {
      copy(reserve, reserveSize, 0, width(reserve));
    }
    if (take == 2 && !prefix) {
      peer(parent, level + BITS, parentSize, far);
    }
    if (reserve != null && !borrow) {
      retain(prefix, reserve, reserveSize);
    }
    return take == 2 ? sizeAt(parent, level + BITS, parentSize, far) : 0;
  }

  // Keep the entire boundary leaf outside the tree. Published vectors
  // may reuse its array. Builders must copy it into their private buffer.
  Object[] pop(AbstractVectorNode<K> root, int level, int size, boolean left) {
    AbstractVectorNode node = root;
    while (node instanceof InnerVectorNode) {
      final AbstractVectorNode[] children = ((InnerVectorNode) node).content;
      node = children[left ? 0 : children.length - 1];
    }
    final Object[] edge = ((ContentVectorNode) node).content;
    keep(root, level, size, size - edge.length, !left);
    return edge;
  }

  ShiftRoot<K> result() {
    return new ShiftRoot<>(first, rootShift);
  }

  private void keep(AbstractVectorNode<K> root, int level, int size, int count, boolean prefix) {
    if (count == 0) {
      first = PersistentRelaxedVector.EMPTY_NODE;
      rootShift = 0;
      return;
    }
    trim(root, level, size, prefix ? count - 1 : size - count, prefix, null, 0, 0);
    lower(count);
  }

  private void lower(int count) {
    if (rootShift <= BITS || width(first) != 2) {
      return;
    }
    // Both rows are at least half full. If they fit, the new root is
    // full, so a second contraction is impossible.
    final InnerVectorNode root = (InnerVectorNode) first;
    if (width(root.content[0]) == MIN && width(root.content[1]) == MIN) {
      begin(rootShift - BITS, MAX);
      peer(root, rootShift, count, 0);
      peer(root, rootShift, count, 1);
      rootShift -= BITS;
    }
  }

  static <K> PersistentRelaxedVector<K> cut(
      PersistentRelaxedVector<K> vector, int count, boolean prefix) {
    final int length = prefix ? count : vector.length - count;
    if (count <= vector.head.length) {
      return prefix
          ? new PersistentRelaxedVector<>(
              Arrays.copyOf(vector.head, count),
              PersistentRelaxedVector.EMPTY_NODE,
              0,
              length,
              EMPTY)
          : new PersistentRelaxedVector<>(
              Arrays.copyOfRange(vector.head, count, vector.head.length),
              vector.root,
              vector.shift,
              length,
              vector.tail);
    }
    final int offset = count - (vector.length - vector.tail.length);
    if (offset >= 0) {
      return prefix
          ? new PersistentRelaxedVector<>(
              vector.head,
              vector.root,
              vector.shift,
              length,
              offset == 0 ? EMPTY : Arrays.copyOf(vector.tail, offset))
          : new PersistentRelaxedVector<>(
              PersistentRelaxedVector.EMPTY_NODE,
              0,
              length,
              Arrays.copyOfRange(vector.tail, offset, vector.tail.length));
    }
    final int index = count - vector.head.length;
    final Object[] edge = fragment(vector.root, vector.shift, prefix ? index - 1 : index, prefix);
    final int size = middle(vector);
    final ClosedRepair<K> repair = new ClosedRepair<>();
    repair.keep(
        vector.root, vector.shift, size, (prefix ? index : size - index) - edge.length, prefix);
    return new PersistentRelaxedVector<>(
        prefix ? vector.head : edge,
        repair.first,
        repair.rootShift,
        length,
        prefix ? edge : vector.tail);
  }

  // Move only a partial boundary leaf into the buffer. A whole leaf stays shared.
  private static Object[] fragment(AbstractVectorNode node, int level, int index, boolean prefix) {
    for (; level > 0; level -= BITS) {
      final InnerVectorNode parent = (InnerVectorNode) node;
      final int slot = parent.locateChild(index, level);
      index -= parent.childOffset(slot, level);
      node = parent.content[slot];
    }
    final Object[] leaf = ((ContentVectorNode) node).content;
    if (prefix) {
      return index + 1 == leaf.length ? EMPTY : Arrays.copyOf(leaf, index + 1);
    }
    return index == 0 ? EMPTY : Arrays.copyOfRange(leaf, index, leaf.length);
  }

  // Return the boundary child and its inward neighbor in one or two nodes.
  // If the buffer absorbed the entire retained piece, only the neighbor remains.
  private Object[] trimBoundary(
      InnerVectorNode parent, int level, int size, int slot, int index, boolean prefix) {
    final int near = prefix ? slot - 1 : slot + 1;
    final AbstractVectorNode node = parent.content[slot];
    final int below = sizeAt(parent, level, size, slot);
    final int local = index - parent.childOffset(slot, level);
    final Object[] edge = fragment(node, level - BITS, local, prefix);
    if (edge.length == (prefix ? local + 1 : below - local)) {
      first = parent.content[near];
      firstSize = sizeAt(parent, level, size, near);
      second = null;
    } else {
      trim(
          node,
          level - BITS,
          below,
          prefix ? local - edge.length : local + edge.length,
          prefix,
          parent,
          size,
          near);
    }
    return edge;
  }

  // The two repairs need disjoint reserves. Write the common parent just once.
  static <K> java.util.List<K> slice(PersistentRelaxedVector<K> vector, int from, int to) {
    final int lo = from - vector.head.length;
    final int hi = to - vector.head.length;
    final int size = middle(vector);
    final int level = vector.shift;
    if (lo > 0 && hi < size && lo < hi && level > 0) {
      final InnerVectorNode root = (InnerVectorNode) vector.root;
      final int leftSlot = root.locateChild(lo, level);
      final int rightSlot = root.locateChild(hi - 1, level);
      if (rightSlot - leftSlot >= 3) {
        final ClosedRepair<K> repair = new ClosedRepair<>();
        final Object[] head = repair.trimBoundary(root, level, size, leftSlot, lo, false);
        final AbstractVectorNode leftFirst = repair.first;
        final AbstractVectorNode leftSecond = repair.second;
        final int leftSize = repair.firstSize;
        final Object[] tail = repair.trimBoundary(root, level, size, rightSlot, hi - 1, true);
        final AbstractVectorNode rightFirst = repair.first;
        final AbstractVectorNode rightSecond = repair.second;
        final int rightSize = repair.firstSize;
        final int count =
            rightSlot - leftSlot + 1 - (leftSecond == null ? 1 : 0) - (rightSecond == null ? 1 : 0);
        repair.begin(level, count);
        repair.child(leftFirst, leftSize);
        if (leftSecond != null) {
          repair.child(
              leftSecond, root.childOffset(leftSlot + 2, level) - lo - head.length - leftSize);
        }
        repair.copy(root, size, leftSlot + 2, rightSlot - 1);
        repair.child(rightFirst, rightSize);
        if (rightSecond != null) {
          repair.child(
              rightSecond, hi - tail.length - root.childOffset(rightSlot - 1, level) - rightSize);
        }
        repair.rootShift = level;
        repair.lower(hi - lo - head.length - tail.length);
        return new PersistentRelaxedVector<>(head, repair.first, repair.rootShift, hi - lo, tail);
      }
    }
    return vector.drop(from).take(to - from);
  }

  // Flush only whole buffers; the new value starts the next outer buffer.
  static <K> PersistentRelaxedVector<K> flush(
      PersistentRelaxedVector<K> vector, boolean left, K item, int length) {
    return flush(vector, left, left ? vector.head : vector.tail, item, length);
  }

  private static <K> PersistentRelaxedVector<K> flush(
      PersistentRelaxedVector<K> vector, boolean left, Object[] full, Object item, int length) {
    final Object[] outer = {item};
    final PersistentRelaxedVector<K> extended = extendRow(vector, left, full, outer, length);
    if (extended != null) {
      return extended;
    }
    final ClosedRepair<K> repair = new ClosedRepair<>(Mode.FLUSH);
    if (left) {
      repair.join(new ContentVectorNode<>(full), 0, MAX, vector.root, vector.shift, middle(vector));
    } else {
      repair.join(vector.root, vector.shift, middle(vector), new ContentVectorNode<>(full), 0, MAX);
    }
    return new PersistentRelaxedVector<>(
        left ? outer : vector.head,
        repair.first,
        repair.rootShift,
        length,
        left ? vector.tail : outer);
  }

  private static <K> PersistentRelaxedVector<K> extendRow(
      PersistentRelaxedVector<K> vector, boolean left, Object[] leaf, Object[] outer, int length) {
    if (vector.shift == 0) {
      return null;
    }
    final InnerVectorNode<K> root =
        RelaxedRebalance.extendRow(
            null, (InnerVectorNode<K>) vector.root, vector.shift, middle(vector), !left, leaf);
    if (root == null) {
      return null;
    }
    return new PersistentRelaxedVector<>(
        left ? outer : vector.head, root, vector.shift, length, left ? vector.tail : outer);
  }

  private static <K> PersistentRelaxedVector<K> end(
      PersistentRelaxedVector<K> vector,
      boolean left,
      int index,
      int remove,
      K value,
      boolean add) {
    final Object[] buffer = left ? vector.head : vector.tail;
    final int newBufferSize = buffer.length - remove + (add ? 1 : 0);
    final int length = vector.length - buffer.length + newBufferSize;
    if (newBufferSize <= MAX) {
      final Object[] out = new Object[newBufferSize];
      System.arraycopy(buffer, 0, out, 0, index);
      System.arraycopy(
          buffer, index + remove, out, index + (add ? 1 : 0), buffer.length - index - remove);
      if (add) {
        out[index] = value;
      }
      return new PersistentRelaxedVector<>(
          left ? out : vector.head, vector.root, vector.shift, length, left ? vector.tail : out);
    }
    // As in the builder, retain the outermost item and flush a full leaf.
    final int from = left ? 1 : 0;
    final int leafIndex = index - from;
    final Object[] full = new Object[MAX];
    System.arraycopy(buffer, from, full, 0, leafIndex);
    full[leafIndex] = value;
    System.arraycopy(buffer, index, full, leafIndex + 1, MAX - leafIndex - 1);
    return flush(vector, left, full, buffer[left ? 0 : MAX - 1], length);
  }
}
