/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.StableHashCode;
import io.usethesource.capsule.Vector;
import io.usethesource.capsule.annotation.Experimental;
import io.usethesource.capsule.annotation.VisibleForTesting;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Relaxed radix balanced (RRB) vector. The first 0 to 32 elements are in the {@code head} array,
 * the last 0 to 32 in the {@code tail} array, and the elements between them in a tree of leaves of
 * up to 32 elements under {@code root}. A <em>Regular</em> inner node has full children, except
 * possibly the last one, and is walked by bit-shift. A <em>Relaxed</em> inner node stores the
 * offsets of children after the first. Its last child's size follows from the size of the node.
 *
 * <p>Every non-root node in the tree of a published vector has 16 to 32 entries. An inner root has
 * at least two children. A published tree with {@code h > 0} inner levels therefore holds at least
 * {@code 2 * 16^h} elements. A full buffer of a builder enters the tree as a leaf. This flush can
 * leave short inner nodes on the outer path at the same end of the tree. This outer path is the
 * builder's <em>pending edge</em> until the builder <em>seals</em> it, that is, repairs its short
 * nodes. The builder seals its pending edge before a flush at the opposite end, and an {@code
 * insertAt} or {@code delete} can seal it too. {@code freeze} seals it only in the vector that it
 * publishes.
 *
 * <p>Costs for {@code n} elements (the combined size for concatenation), counting each element
 * comparison or hash computation as one operation:
 *
 * <ul>
 *   <li>{@code get} and {@code update}: O(log n), and O(1) for an index in the head or tail.
 *   <li>{@code pushBack} and {@code pushFront}: O(1) while the tail or head has room. A full tail
 *       or head enters the tree as one leaf, in O(log n), at most once in 32 calls at the same end
 *       that each extend the result of the previous one.
 *   <li>{@code take}, {@code drop}, {@code insertAt}, {@code delete} and {@code subList}: O(log n).
 *       A cut can move part of a leaf into an end buffer. Edits may redistribute entries with a
 *       bounded number of siblings at each level. {@code subList} returns a vector of this class
 *       that shares structure with this vector.
 *   <li>{@code concatenate}: O(log n) for two vectors of this class. It joins the facing edges of
 *       their trees. An operand of bounded size may be packed with a buffer instead. A right
 *       operand of another {@code Vector.Immutable} implementation is first rebuilt element by
 *       element. If the iterator of such an operand returns more or fewer elements than its {@code
 *       size()}, {@code concatenate} throws {@link IllegalArgumentException}.
 *   <li>Iterators and spliterators: O(log n) to position, then amortised O(1) per element in one
 *       direction. A full traversal, including {@code toArray}, takes O(n).
 *   <li>{@code contains}, {@code indexOf} and {@code lastIndexOf}: O(n).
 *   <li>{@code hashCode}: O(n) for the first call. If every element has a stable hash code (see
 *       below), the vector and its inner nodes cache their hash codes, including 0. Later calls on
 *       the vector then cost O(1). After {@code update} of such a hashed vector, the first call
 *       visits O(log n) nodes. It hashes the head, tail and any changed leaf. Leaves do not cache
 *       0, so it may also hash unchanged leaves directly below the vector or a changed inner node.
 *   <li>{@code equals} of the vector and of its transient builder: O(n). It returns {@code false}
 *       in O(1) if both operands are vectors of this class with different cached hash codes.
 *       Against a vector or a transient builder of this class, it skips each subtree and array
 *       range that both hold at the same index. So two versions of one vector compare in time that
 *       depends on the subtrees and ranges that they do not share.
 *   <li>The transient builder of {@link #asTransient()} writes its head and tail in place, so its
 *       {@code pushBack} and {@code pushFront} cost O(1) except at a flush, at most once in 32
 *       pushes at the same end without {@code insertAt} or {@code delete} between them. A flush
 *       costs O(log n). The builder's {@code get} and {@code update} cost O(log n), and O(1) for an
 *       index in a buffer. Its {@code insertAt} and {@code delete} cost O(log n), including any
 *       seal of the pending edge. Its {@code subList} returns a view in O(1), and its {@code
 *       hashCode} costs O(n) on every call. {@code asTransient} takes O(1). {@code freeze} takes
 *       O(1) without a pending edge. With one, it takes O(log n) to check the pending edge and to
 *       seal it if necessary.
 * </ul>
 *
 * <p>{@code take(count)} returns the instance that {@link #of()} returns if {@code count <= 0}, and
 * otherwise this vector if {@code count >= size()}. {@code drop(count)} returns this vector if
 * {@code count <= 0}, and otherwise the instance that {@link #of()} returns if {@code count >=
 * size()}. {@code subList(from, to)} returns the instance that {@link #of()} returns if {@code from
 * == to}, and otherwise this vector if {@code from == 0} and {@code to == size()}. {@code
 * concatenate(that)} returns this vector if this vector is not empty and {@code that} is empty. If
 * this vector is empty, it returns {@code that} if {@code that} is a {@code
 * PersistentRelaxedVector}, and otherwise the instance that {@link #of()} returns if {@code that}
 * is empty.
 *
 * <p>Membership and index searches on the vector and its transient builder scan in element order
 * (in reverse for {@code lastIndexOf}), with at most one comparison per element. If the probe's
 * {@code equals} structurally changes the builder being searched or updates an element in its tree,
 * the search throws {@link java.util.ConcurrentModificationException}. {@code a.equals(b)} compares
 * each pair of elements at most once, and calls {@code equals} on the element of {@code a}. When
 * both operands are Capsule vectors or their transient builders, the comparison throws {@link
 * java.util.ConcurrentModificationException} if an element's {@code equals} call structurally
 * changes a participating builder or updates an element in that builder's tree.
 *
 * <p>An element has a stable hash code if one of these holds:
 *
 * <ul>
 *   <li>It is {@code null} or an enum constant.
 *   <li>Its class uses the {@code hashCode} and {@code equals} methods of {@link Object}, as arrays
 *       do.
 *   <li>Its class is exactly {@code String}, a boxed primitive type, {@code BigInteger}, {@code
 *       BigDecimal}, {@code UUID}, {@link PersistentTrieSet} or {@link PersistentTrieMap}.
 *   <li>Its class is exactly one of the {@code java.time} classes {@code Instant}, {@code
 *       Duration}, {@code Period}, {@code LocalDate}, {@code LocalTime}, {@code LocalDateTime},
 *       {@code OffsetTime}, {@code OffsetDateTime}, {@code ZonedDateTime}, {@code ZoneOffset},
 *       {@code Year}, {@code YearMonth} or {@code MonthDay}.
 *   <li>Its class implements {@link StableHashCode}.
 *   <li>It is a vector of this class that has cached its hash code.
 * </ul>
 *
 * A node or a vector that holds another element does not cache its hash code. So the next {@code
 * hashCode} call shows a change of such an element.
 *
 * <p>{@code update} with the element already at the index (the same reference) returns this vector.
 * A builder from {@link #asTransient()} that has not changed freezes to this vector.
 *
 * <p>A vector serializes through the nested proxy class {@code
 * PersistentRelaxedVector$SerializationProxy}. The serialized form is {@link Experimental} and can
 * change in any release. The proxy writes the format version 1 and the size as {@code int}s, then
 * each element in order through {@code writeObject}. Reading throws {@link
 * java.io.InvalidObjectException} on another format version, on a negative size, and on a stream
 * that names this class. Reading rebuilds the vector with {@code pushBack} on a builder, so each
 * copy has its own tree, even for versions that share subtrees. The empty vector reads back as the
 * instance that {@link #of()} returns. An element that refers back to its vector reads back with a
 * reference to the proxy in place of the vector. If the proxy is not an instance of the type of
 * that reference, reading throws an exception. The exception is {@link ClassCastException} for a
 * field, for example of type {@code Vector.Immutable} or {@code List}, and {@link
 * ArrayStoreException} for an array element. The builder of {@link #asTransient()} is not
 * serializable.
 */
@Experimental
@SuppressWarnings({"unchecked", "rawtypes"})
public final class PersistentRelaxedVector<K>
    implements Vector.Immutable<K>, java.util.RandomAccess, java.io.Serializable {

  private static final long serialVersionUID = 43L;

  private static final java.io.ObjectStreamField[] serialPersistentFields = {};

  static final int BIT_COUNT_OF_INDEX = AbstractVectorNode.BIT_COUNT_OF_INDEX;
  static final int BIT_PARTITION_SIZE = AbstractVectorNode.BIT_PARTITION_SIZE;
  static final int BIT_PARTITION_MASK = AbstractVectorNode.BIT_PARTITION_MASK;

  static final AbstractVectorNode EMPTY_NODE = new ContentVectorNode<>(new Object[] {});

  private static final Object[] EMPTY_ARRAY = new Object[0];

  private static final PersistentRelaxedVector EMPTY_VECTOR =
      new PersistentRelaxedVector<>(EMPTY_NODE, 0, 0, new Object[] {});

  final Object[] head;
  final AbstractVectorNode<K> root;
  final int shift;
  final int length;
  final Object[] tail;
  private transient int hash;
  private transient boolean hashIsZero;

  PersistentRelaxedVector(AbstractVectorNode<K> root, int shift, int length, Object[] tail) {
    this(EMPTY_ARRAY, root, shift, length, tail);
  }

  PersistentRelaxedVector(
      Object[] head, AbstractVectorNode<K> root, int shift, int length, Object[] tail) {
    this.head = head;
    this.root = root;
    this.shift = shift;
    this.length = length;
    this.tail = tail;
  }

  private Object writeReplace() {
    return new SerializationProxy(this);
  }

  private void readObject(java.io.ObjectInputStream in) throws java.io.InvalidObjectException {
    throw new java.io.InvalidObjectException(
        "PersistentRelaxedVector is deserialized through its serialization proxy");
  }

  private static final class SerializationProxy implements java.io.Serializable {

    private static final long serialVersionUID = 1L;

    private static final int FORMAT_VERSION = 1;

    private transient Vector.Immutable<?> vector;

    SerializationProxy(Vector.Immutable<?> vector) {
      this.vector = vector;
    }

    private void writeObject(java.io.ObjectOutputStream out) throws java.io.IOException {
      out.defaultWriteObject();
      out.writeInt(FORMAT_VERSION);
      out.writeInt(vector.size());
      for (Object item : vector) {
        out.writeObject(item);
      }
    }

    private void readObject(java.io.ObjectInputStream in)
        throws java.io.IOException, ClassNotFoundException {
      in.defaultReadObject();
      final int version = in.readInt();
      if (version != FORMAT_VERSION) {
        throw new java.io.InvalidObjectException(
            "Unsupported serialized vector format version " + version);
      }
      final int size = in.readInt();
      if (size < 0) {
        throw new java.io.InvalidObjectException("Negative serialized vector size " + size);
      }
      // A stream can claim any size, so the vector grows only with the elements read from it.
      final Vector.Transient<Object> builder = PersistentRelaxedVector.of().asTransient();
      for (int i = 0; i < size; i++) {
        builder.pushBack(in.readObject());
      }
      vector = builder.freeze();
    }

    private Object readResolve() {
      return vector;
    }
  }

  /** Returns the empty vector. */
  public static <K> Vector.Immutable<K> of() {
    return EMPTY_VECTOR;
  }

  /** Returns a vector of the given element. */
  public static <K> Vector.Immutable<K> of(K item) {
    return new PersistentRelaxedVector<>(EMPTY_NODE, 0, 1, new Object[] {item});
  }

  /** Returns a vector of the given elements. */
  public static <K> Vector.Immutable<K> of(K item0, K item1) {
    return new PersistentRelaxedVector<>(EMPTY_NODE, 0, 2, new Object[] {item0, item1});
  }

  /** Returns a vector of the given elements. */
  public static <K> Vector.Immutable<K> of(K item0, K item1, K item2) {
    return new PersistentRelaxedVector<>(EMPTY_NODE, 0, 3, new Object[] {item0, item1, item2});
  }

  /** Returns a vector of the given elements. */
  public static <K> Vector.Immutable<K> of(K item0, K item1, K item2, K item3) {
    return new PersistentRelaxedVector<>(
        EMPTY_NODE, 0, 4, new Object[] {item0, item1, item2, item3});
  }

  /** Returns a vector of the given elements. */
  public static <K> Vector.Immutable<K> of(K item0, K item1, K item2, K item3, K item4) {
    return new PersistentRelaxedVector<>(
        EMPTY_NODE, 0, 5, new Object[] {item0, item1, item2, item3, item4});
  }

  private static <K> PersistentRelaxedVector<K> from(Vector.Immutable<K> source, int size) {
    if (source instanceof PersistentRelaxedVector) {
      return (PersistentRelaxedVector<K>) source;
    }
    // The join uses the declared size to compute the result's tree length.
    final Vector.Transient<K> builder = PersistentRelaxedVector.<K>of().asTransient();
    final java.util.Iterator<K> items = source.iterator();
    while (builder.size() < size && items.hasNext()) {
      builder.pushBack(items.next());
    }
    if (builder.size() != size || items.hasNext()) {
      throw new IllegalArgumentException("Vector size does not match its iterator");
    }
    return (PersistentRelaxedVector<K>) builder.freeze();
  }

  @Override
  public int size() {
    return length;
  }

  @Override
  public boolean isEmpty() {
    return length == 0;
  }

  @Override
  public boolean contains(Object object) {
    return indexOf(object) >= 0;
  }

  @Override
  public K get(int index) {
    if (index < 0 || index >= length) {
      throw new IndexOutOfBoundsException(
          String.format("Index %d out of interval [0,%d)", index, length));
    }
    final int headLength = head.length;
    if (index < headLength) {
      return (K) head[index];
    }
    final int tailOffset = length - tail.length;
    if (index >= tailOffset) {
      return (K) tail[index - tailOffset];
    }
    return walkTree(index - headLength);
  }

  private K walkTree(int index) {
    int residue = index;
    int currentShift = shift;
    AbstractVectorNode<K> node = root;
    // Only the root can have two children in a half-full tree.
    // Its single interior cut determines both the child and its base.
    if (currentShift > 0) {
      final InnerVectorNode<K> inner = (InnerVectorNode<K>) node;
      if (inner.cumulativeSizes.length == 1) {
        final int cut = inner.cumulativeSizes[0];
        final int side = residue < cut ? 0 : 1;
        residue -= side * cut;
        node = inner.content[side];
        currentShift -= BIT_PARTITION_SIZE;
      }
    }
    while (currentShift > 0) {
      final InnerVectorNode<K> inner = (InnerVectorNode<K>) node;
      int slot = currentShift < Integer.SIZE ? residue >>> currentShift : 0;
      final int[] cuts = inner.cumulativeSizes;
      if (cuts.length == 0) {
        residue -= slot << currentShift;
      } else {
        // Repeat the radix estimate from this child's start. No child
        // spans more than 2^currentShift elements, so we cannot overshoot.
        if (slot != 0) {
          slot += (residue - cuts[slot - 1]) >>> currentShift;
        }
        while (slot < cuts.length && cuts[slot] <= residue) {
          slot++;
        }
        if (slot != 0) {
          residue -= cuts[slot - 1];
        }
      }
      node = inner.content[slot];
      currentShift -= BIT_PARTITION_SIZE;
    }
    return (K) ((ContentVectorNode<K>) node).content[residue];
  }

  @Override
  public int indexOf(Object object) {
    return findFirst(
        head,
        0,
        head.length,
        root,
        shift,
        length - head.length - tail.length,
        tail,
        tail.length,
        object,
        null);
  }

  private static boolean matches(Object probe, Object item, TransientRelaxedVector<?> builder) {
    if (builder == null) {
      return java.util.Objects.equals(probe, item);
    }
    return builder.checkedEquals(probe, item);
  }

  // headOffset is 0 for a vector's head and the number of free slots for a builder's head buffer.
  private static int findFirst(
      Object[] head,
      int headOffset,
      int headLength,
      AbstractVectorNode<?> root,
      int shift,
      int treeLength,
      Object[] tail,
      int tailLength,
      Object object,
      TransientRelaxedVector<?> builder) {
    for (int i = 0; i < headLength; i++) {
      if (matches(object, head[headOffset + i], builder)) {
        return i;
      }
    }
    if (treeLength > 0) {
      final int found = findFirstInTree(root, shift, headLength, object, builder);
      if (found >= 0) {
        return found;
      }
    }
    final int tailOffset = headLength + treeLength;
    for (int i = 0; i < tailLength; i++) {
      if (matches(object, tail[i], builder)) {
        return tailOffset + i;
      }
    }
    return -1;
  }

  @Override
  public int lastIndexOf(Object object) {
    return findLast(
        head,
        0,
        head.length,
        root,
        shift,
        length - head.length - tail.length,
        tail,
        tail.length,
        object,
        null);
  }

  private static int findLast(
      Object[] head,
      int headOffset,
      int headLength,
      AbstractVectorNode<?> root,
      int shift,
      int treeLength,
      Object[] tail,
      int tailLength,
      Object object,
      TransientRelaxedVector<?> builder) {
    final int tailOffset = headLength + treeLength;
    for (int i = tailLength - 1; i >= 0; i--) {
      if (matches(object, tail[i], builder)) {
        return tailOffset + i;
      }
    }
    if (treeLength > 0) {
      final int found = findLastInTree(root, shift, headLength, object, builder);
      if (found >= 0) {
        return found;
      }
    }
    for (int i = headLength - 1; i >= 0; i--) {
      if (matches(object, head[headOffset + i], builder)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Recursive left-to-right tree walk that returns the index of the first leaf element equal to
   * {@code target}, counted from {@code leafBase}, or {@code -1} if absent. An {@code Object[]}
   * loop scans each leaf, so the search visits every node once instead of descending from the root
   * for each element.
   */
  private static <K> int findFirstInTree(
      AbstractVectorNode<K> node,
      int currentShift,
      int leafBase,
      Object target,
      TransientRelaxedVector<?> builder) {
    if (node instanceof ContentVectorNode) {
      final Object[] content = ((ContentVectorNode<K>) node).content;
      for (int i = 0; i < content.length; i++) {
        if (matches(target, content[i], builder)) {
          return leafBase + i;
        }
      }
      return -1;
    }
    final InnerVectorNode<K> inner = (InnerVectorNode<K>) node;
    final AbstractVectorNode[] children = inner.content;
    final int[] cumulativeSizes = inner.cumulativeSizes;
    final int childShift = currentShift - BIT_PARTITION_SIZE;
    if (cumulativeSizes.length == 0) {
      final int childWidth = childCapacity(currentShift);
      int childBase = leafBase;
      for (int i = 0; i < children.length; i++) {
        final int found =
            findFirstInTree(
                (AbstractVectorNode<K>) children[i], childShift, childBase, target, builder);
        if (found >= 0) {
          return found;
        }
        childBase += childWidth;
      }
      return -1;
    }
    int previousOffset = 0;
    for (int i = 0; i < children.length; i++) {
      final int found =
          findFirstInTree(
              (AbstractVectorNode<K>) children[i],
              childShift,
              leafBase + previousOffset,
              target,
              builder);
      if (found >= 0) {
        return found;
      }
      if (i < cumulativeSizes.length) {
        previousOffset = cumulativeSizes[i];
      }
    }
    return -1;
  }

  /**
   * Right-to-left counterpart to {@link #findFirstInTree}. Walks children and leaf elements in
   * reverse so the first match the recursion returns is the largest matching global index.
   */
  private static <K> int findLastInTree(
      AbstractVectorNode<K> node,
      int currentShift,
      int leafBase,
      Object target,
      TransientRelaxedVector<?> builder) {
    if (node instanceof ContentVectorNode) {
      final Object[] content = ((ContentVectorNode<K>) node).content;
      for (int i = content.length - 1; i >= 0; i--) {
        if (matches(target, content[i], builder)) {
          return leafBase + i;
        }
      }
      return -1;
    }
    final InnerVectorNode<K> inner = (InnerVectorNode<K>) node;
    final AbstractVectorNode[] children = inner.content;
    final int[] cumulativeSizes = inner.cumulativeSizes;
    final int childShift = currentShift - BIT_PARTITION_SIZE;
    if (cumulativeSizes.length == 0) {
      final int childWidth = childCapacity(currentShift);
      for (int i = children.length - 1; i >= 0; i--) {
        final int childBase = leafBase + i * childWidth;
        final int found =
            findLastInTree(
                (AbstractVectorNode<K>) children[i], childShift, childBase, target, builder);
        if (found >= 0) {
          return found;
        }
      }
      return -1;
    }
    for (int i = children.length - 1; i >= 0; i--) {
      final int previousOffset = (i == 0) ? 0 : cumulativeSizes[i - 1];
      final int found =
          findLastInTree(
              (AbstractVectorNode<K>) children[i],
              childShift,
              leafBase + previousOffset,
              target,
              builder);
      if (found >= 0) {
        return found;
      }
    }
    return -1;
  }

  @Override
  public Vector.Immutable<K> update(int index, K item) {
    if (index < 0 || index >= length) {
      throw new IndexOutOfBoundsException(
          String.format("Index %d out of interval [0,%d)", index, length));
    }
    final int headLength = head.length;
    if (index < headLength) {
      if (head[index] == item) {
        return this;
      }
      final Object[] newHead = new Object[headLength];
      System.arraycopy(head, 0, newHead, 0, headLength);
      newHead[index] = item;
      return new PersistentRelaxedVector<>(newHead, root, shift, length, tail);
    }
    final int tailOffset = length - tail.length;
    if (index >= tailOffset) {
      if (tail[index - tailOffset] == item) {
        return this;
      }
      final Object[] newTail = new Object[tail.length];
      System.arraycopy(tail, 0, newTail, 0, tail.length);
      newTail[index - tailOffset] = item;
      return new PersistentRelaxedVector<>(head, root, shift, length, newTail);
    }
    final AbstractVectorNode<K> newRoot = root.update(null, index - headLength, item, shift);
    if (newRoot == root) {
      return this;
    }
    return new PersistentRelaxedVector<>(head, newRoot, shift, length, tail);
  }

  @Override
  public Vector.Immutable<K> pushBack(K item) {
    final int newLength = Math.incrementExact(length);
    if (tail.length < BIT_COUNT_OF_INDEX) {
      final Object[] newTail = new Object[tail.length + 1];
      System.arraycopy(tail, 0, newTail, 0, tail.length);
      newTail[tail.length] = item;
      return new PersistentRelaxedVector<>(head, root, shift, newLength, newTail);
    }
    return ClosedRepair.flush(this, false, item, newLength);
  }

  @Override
  public Vector.Immutable<K> pushFront(K item) {
    final int newLength = Math.incrementExact(length);
    if (head.length < BIT_COUNT_OF_INDEX) {
      // Store the element after the copy. Storing it first makes C2 zero the whole new array.
      final Object[] newHead = new Object[head.length + 1];
      System.arraycopy(head, 0, newHead, 1, head.length);
      newHead[0] = item;
      return new PersistentRelaxedVector<>(newHead, root, shift, newLength, tail);
    }
    return ClosedRepair.flush(this, true, item, newLength);
  }

  @Override
  public Vector.Immutable<K> take(int count) {
    if (count <= 0) {
      return EMPTY_VECTOR;
    }
    if (count >= length) {
      return this;
    }
    return ClosedRepair.cut(this, count, true);
  }

  @Override
  public Vector.Immutable<K> drop(int count) {
    if (count <= 0) {
      return this;
    }
    if (count >= length) {
      return EMPTY_VECTOR;
    }
    return ClosedRepair.cut(this, count, false);
  }

  @Override
  public Vector.Immutable<K> concatenate(Vector.Immutable<K> that) {
    final int rightSize = that.size();
    final int newLength = Math.addExact(length, rightSize);
    final PersistentRelaxedVector<K> right = from(that, rightSize);
    if (this.length == 0) {
      return right;
    }
    if (rightSize == 0) {
      return this;
    }
    return ClosedRepair.concat(this, right, newLength);
  }

  @Override
  public Vector.Immutable<K> insertAt(int index, K item) {
    if (index < 0 || index > length) {
      throw new IndexOutOfBoundsException(
          String.format("Index %d out of interval [0,%d]", index, length));
    }
    if (index == 0) {
      return pushFront(item);
    }
    if (index == length) {
      return pushBack(item);
    }
    Math.incrementExact(length);
    return ClosedRepair.edit(this, index, true, item);
  }

  @Override
  public Vector.Immutable<K> delete(int index) {
    if (index < 0 || index >= length) {
      throw new IndexOutOfBoundsException(
          String.format("Index %d out of interval [0,%d)", index, length));
    }
    return length == 1 ? of() : ClosedRepair.edit(this, index, false, null);
  }

  @Override
  public boolean isTransientSupported() {
    return true;
  }

  @Override
  public Vector.Transient<K> asTransient() {
    return new TransientRelaxedVector<>(this);
  }

  @Override
  public java.util.Iterator<K> iterator() {
    return new TrieListIterator<>(
        head, 0, head.length, root, shift, length - head.length - tail.length, tail, length, 0);
  }

  @Override
  public java.util.ListIterator<K> listIterator() {
    return new TrieListIterator<>(
        head, 0, head.length, root, shift, length - head.length - tail.length, tail, length, 0);
  }

  @Override
  public java.util.ListIterator<K> listIterator(int index) {
    if (index < 0 || index > length) {
      throw new IndexOutOfBoundsException(
          String.format("Index %d out of interval [0,%d]", index, length));
    }
    return new TrieListIterator<>(
        head, 0, head.length, root, shift, length - head.length - tail.length, tail, length, index);
  }

  @Override
  public java.util.Spliterator<K> spliterator() {
    return new TrieSpliterator<>(
        head, root, shift, length - head.length - tail.length, tail, 0, length);
  }

  @Override
  public java.util.List<K> subList(int fromIndex, int toIndex) {
    java.util.Objects.checkFromToIndex(fromIndex, toIndex, length);
    return ClosedRepair.slice(this, fromIndex, toIndex);
  }

  @Override
  public Object[] toArray() {
    return stream().toArray();
  }

  @Override
  @SuppressWarnings("NullableProblems")
  public <T> T[] toArray(T[] array) {
    return stream().collect(java.util.stream.Collectors.toList()).toArray(array);
  }

  @Override
  public K set(int index, K element) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void add(int index, K element) {
    throw new UnsupportedOperationException();
  }

  @Override
  public K remove(int index) {
    throw new UnsupportedOperationException();
  }

  @Override
  public boolean add(K element) {
    throw new UnsupportedOperationException();
  }

  @Override
  public boolean remove(Object object) {
    throw new UnsupportedOperationException();
  }

  @Override
  public boolean containsAll(java.util.Collection<?> collection) {
    return collection.stream().allMatch(this::contains);
  }

  @Override
  @SuppressWarnings("NullableProblems")
  public boolean addAll(java.util.Collection<? extends K> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  @SuppressWarnings("NullableProblems")
  public boolean addAll(int index, java.util.Collection<? extends K> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  @SuppressWarnings("NullableProblems")
  public boolean removeAll(java.util.Collection<?> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  @SuppressWarnings("NullableProblems")
  public boolean retainAll(java.util.Collection<?> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void clear() {
    throw new UnsupportedOperationException();
  }

  @Override
  public boolean equals(Object other) {
    if (other == this) {
      return true;
    }
    if (other instanceof PersistentRelaxedVector) {
      final PersistentRelaxedVector<?> that = (PersistentRelaxedVector<?>) other;
      if (length != that.length) {
        return false;
      }
      final int thisHash = hash;
      final int thatHash = that.hash;
      if (thisHash != thatHash
          && (thisHash != 0 || hashIsZero)
          && (thatHash != 0 || that.hashIsZero)) {
        return false;
      }
      if (root == that.root && head.length == that.head.length) {
        return java.util.Arrays.equals(head, that.head) && java.util.Arrays.equals(tail, that.tail);
      }
      if (root == EMPTY_NODE && that.root == EMPTY_NODE) {
        return headAndTailEqual(that);
      }
      return SegmentWalk.elementsEqual(segmentWalk(), that.segmentWalk());
    }
    if (other instanceof TransientRelaxedVector) {
      final TransientRelaxedVector<?> that = (TransientRelaxedVector<?>) other;
      return length == that.length && SegmentWalk.elementsEqual(segmentWalk(), that.segmentWalk());
    }
    if (!(other instanceof java.util.List)) {
      return false;
    }
    final java.util.List<?> that = (java.util.List<?>) other;
    if (this.length != that.size()) {
      return false;
    }
    final java.util.Iterator<K> left = this.iterator();
    final java.util.Iterator<?> right = that.iterator();
    while (left.hasNext() && right.hasNext()) {
      if (!java.util.Objects.equals(left.next(), right.next())) {
        return false;
      }
    }
    return !left.hasNext() && !right.hasNext();
  }

  private boolean headAndTailEqual(PersistentRelaxedVector<?> that) {
    for (int i = 0; i < length; i++) {
      final Object mine = i < head.length ? head[i] : tail[i - head.length];
      final Object theirs = i < that.head.length ? that.head[i] : that.tail[i - that.head.length];
      if (!java.util.Objects.equals(mine, theirs)) {
        return false;
      }
    }
    return true;
  }

  private SegmentWalk segmentWalk() {
    return new SegmentWalk(
        head,
        0,
        head.length,
        root,
        shift,
        length - head.length - tail.length,
        tail,
        tail.length,
        null,
        0,
        0);
  }

  @Override
  public int hashCode() {
    int h = hash;
    if (h == 0 && !hashIsZero) {
      final long headHash = hashElements(1, head);
      h = (int) headHash;
      final int treeLength = length - head.length - tail.length;
      long treeHash = ALL_STABLE;
      if (treeLength > 0) {
        treeHash = root.elementsHashCode(treeLength, shift);
        // List hash codes compose as hash(a ++ b) = (hash(a) - 1) * 31^size(b) + hash(b).
        h = (h - 1) * pow31(treeLength) + (int) treeHash;
      }
      final long tailHash = hashElements(h, tail);
      h = (int) tailHash;
      if ((headHash & treeHash & tailHash & ALL_STABLE) != 0) {
        if (h == 0) {
          hashIsZero = true;
        } else {
          hash = h;
        }
      }
    }
    return h;
  }

  boolean hasCachedHashCode() {
    return hash != 0 || hashIsZero;
  }

  /**
   * Continues the {@code java.util.List} hash code {@code h} over {@code items}. Returns the result
   * in the low 32 bits, with {@link #ALL_STABLE} set if every element has a stable hash code.
   */
  static long hashElements(int h, Object[] items) {
    Class<?> stableClass = null;
    for (int i = 0; i < items.length; i++) {
      final Object item = items[i];
      if (item == null) {
        h = 31 * h;
        continue;
      }
      h = 31 * h + item.hashCode();
      final Class<?> type = item.getClass();
      if (type != stableClass) {
        if (stableClass != null || !STABLE_HASH_CODE.get(type)) {
          // With elements of several classes, the hashCode call is megamorphic, and a check in
          // the hashing loop makes that loop slower on JDK 11.
          final int hash32 = hashElementsFrom(h, items, i + 1);
          return withStability(hash32, haveStableHashCodes(items, i, stableClass) ? ALL_STABLE : 0);
        }
        stableClass = type;
      }
    }
    return withStability(h, ALL_STABLE);
  }

  private static int hashElementsFrom(int h, Object[] items, int from) {
    for (int i = from; i < items.length; i++) {
      final Object item = items[i];
      h = 31 * h + (item == null ? 0 : item.hashCode());
    }
    return h;
  }

  /**
   * Returns whether every element from {@code from} on has a stable hash code. {@code stableClass}
   * is {@code null} or a class with stable hash codes. Call it only after {@code hashCode} on these
   * elements: a nested vector counts as stable if that call cached its hash code.
   */
  private static boolean haveStableHashCodes(Object[] items, int from, Class<?> stableClass) {
    Class<?> secondStableClass = null;
    Class<?> otherStableClass = null;
    for (int i = from; i < items.length; i++) {
      final Object item = items[i];
      if (item == null) {
        continue;
      }
      final Class<?> type = item.getClass();
      if (type == stableClass || type == secondStableClass || type == otherStableClass) {
        continue;
      }
      if (item instanceof PersistentRelaxedVector) {
        if (!((PersistentRelaxedVector<?>) item).hasCachedHashCode()) {
          return false;
        }
      } else if (!STABLE_HASH_CODE.get(type)) {
        return false;
      } else if (stableClass == null) {
        stableClass = type;
      } else if (secondStableClass == null) {
        secondStableClass = type;
      } else {
        otherStableClass = type;
      }
    }
    return true;
  }

  private static final long ALL_STABLE = Long.MIN_VALUE;

  private static long withStability(int h, long allStable) {
    return (h & 0xFFFF_FFFFL) | allStable;
  }

  static int pow31(int exponent) {
    int result = 1;
    int base = 31;
    for (int e = exponent; e != 0; e >>>= 1) {
      if ((e & 1) != 0) {
        result *= base;
      }
      base *= base;
    }
    return result;
  }

  // hasStableHashCode matches these classes exactly, because BigInteger, BigDecimal and the trie
  // classes are not final. The trie classes qualify because they fix their hash code at
  // construction.
  private static final java.util.Set<Class<?>> STABLE_VALUE_CLASSES =
      java.util.Set.of(
          String.class,
          Boolean.class,
          Character.class,
          Byte.class,
          Short.class,
          Integer.class,
          Long.class,
          Float.class,
          Double.class,
          java.math.BigInteger.class,
          java.math.BigDecimal.class,
          java.util.UUID.class,
          java.time.Instant.class,
          java.time.Duration.class,
          java.time.Period.class,
          java.time.LocalDate.class,
          java.time.LocalTime.class,
          java.time.LocalDateTime.class,
          java.time.OffsetTime.class,
          java.time.OffsetDateTime.class,
          java.time.ZonedDateTime.class,
          java.time.ZoneOffset.class,
          java.time.Year.class,
          java.time.YearMonth.class,
          java.time.MonthDay.class,
          PersistentTrieSet.class,
          PersistentTrieMap.class);

  static boolean hasStableHashCode(Class<?> type) {
    if (StableHashCode.class.isAssignableFrom(type)
        || Enum.class.isAssignableFrom(type)
        || STABLE_VALUE_CLASSES.contains(type)) {
      return true;
    }
    // A class that overrides equals but not hashCode breaks the hashCode contract. Then equals
    // of two hashed vectors would return false where their elements are equal.
    try {
      return type.getMethod("hashCode").getDeclaringClass() == Object.class
          && type.getMethod("equals", Object.class).getDeclaringClass() == Object.class;
    } catch (NoSuchMethodException | SecurityException | LinkageError e) {
      // getMethod loads the parameter and return types of all public methods of the class.
      return false;
    }
  }

  private static final ClassValue<Boolean> STABLE_HASH_CODE =
      new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
          return hasStableHashCode(type);
        }
      };

  @Override
  public String toString() {
    return stream()
        .map(java.util.Objects::toString)
        .collect(java.util.stream.Collectors.joining(", ", "[", "]"));
  }

  /**
   * Checks the RRB structure of this vector, for tests, and throws {@link IllegalStateException} on
   * a violation. This method checks the shift, the head and tail lengths and the {@link
   * #EMPTY_NODE} root of an empty tree. It also checks that the leaf sizes add up to the number of
   * elements in the tree. {@link AbstractVectorNode#checkInvariants(int)} checks the nodes. Every
   * leaf must have the depth that the shift gives, and every node 1 to 32 entries. Every non-last
   * child of a Regular node must be full. Every size table must match the child sizes. These checks
   * do not cover occupancy, that is, 16 to 32 entries in a non-root node and at least two children
   * in an inner root. The test helper {@code PersistentRelaxedVectorOccupancy} checks occupancy.
   */
  @VisibleForTesting
  void checkInvariants() {
    if (shift < 0 || shift % BIT_PARTITION_SIZE != 0) {
      throw new IllegalStateException(
          "shift " + shift + " is not a non-negative multiple of " + BIT_PARTITION_SIZE);
    }
    if (head.length > BIT_COUNT_OF_INDEX) {
      throw new IllegalStateException(
          "head length " + head.length + " out of [0, " + BIT_COUNT_OF_INDEX + "]");
    }
    if (tail.length < 0 || tail.length > BIT_COUNT_OF_INDEX) {
      throw new IllegalStateException(
          "tail length " + tail.length + " out of [0, " + BIT_COUNT_OF_INDEX + "]");
    }
    final int treeLength = length - head.length - tail.length;
    if (treeLength < 0) {
      throw new IllegalStateException("treeLength " + treeLength + " < 0");
    }
    final int expectedDepth = shift / BIT_PARTITION_SIZE;
    if (treeLength == 0) {
      if (root != EMPTY_NODE) {
        throw new IllegalStateException("treeLength == 0 but root is not the singleton EMPTY_NODE");
      }
    } else {
      final int observed = root.checkInvariants(expectedDepth);
      if (observed != treeLength) {
        throw new IllegalStateException(
            "sum of leaf sizes " + observed + " != treeLength " + treeLength);
      }
    }
  }

  /** Builds a Relaxed inner node from children and their size table, for hand-built test trees. */
  @VisibleForTesting
  static <K> AbstractVectorNode<K> relaxedInner(
      AbstractVectorNode<K>[] children, int[] cumulativeSizes) {
    return new InnerVectorNode<>(children, cumulativeSizes);
  }

  /** Nodes use identity equality; compare vectors, not nodes, for sequence equality. */
  abstract static class AbstractVectorNode<K> {

    static final int BIT_COUNT_OF_INDEX = 32;
    static final int BIT_PARTITION_SIZE = 5;
    static final int BIT_PARTITION_MASK = 0b11111;

    abstract K get(int index, int shift);

    abstract AbstractVectorNode<K> update(
        AtomicReference<Thread> mutator, int index, K item, int shift);

    /**
     * Hashes the {@code size} elements of this subtree as a {@code java.util.List}. Returns the
     * hash code in the low 32 bits, with {@link #ALL_STABLE} set if every element has a stable hash
     * code. Only leaves use 0 as the uncached sentinel for stable elements. Call it only on the
     * tree of a vector that user code can reach. The nodes of such a vector have no owner or belong
     * to a frozen builder. A builder writes the nodes that it owns in place. A hash code cached in
     * such a node, or in a node above it, would go stale.
     */
    abstract long elementsHashCode(int size, int shift);

    @VisibleForTesting
    abstract boolean hasCachedHashCode();

    /**
     * Validates this subtree's structural invariants and returns its element count. Throws {@link
     * IllegalStateException} on any violation.
     */
    abstract int checkInvariants(int remainingDepth);
  }

  // A sparse tree can be taller than an int index. In that case no child can fill its span.
  static int childCapacity(int shift) {
    return shift < Integer.SIZE - 1 ? 1 << shift : Integer.MAX_VALUE;
  }

  private static boolean isAllowedToEdit(AtomicReference<?> owner, AtomicReference<?> token) {
    return owner != null && (owner == token);
  }

  static <K> AbstractVectorNode<K> newPath(
      AtomicReference<Thread> mutator, AbstractVectorNode<K> node, int level) {
    if (level == 0) {
      return node;
    }
    final AbstractVectorNode[] content =
        new AbstractVectorNode[] {newPath(mutator, node, level - BIT_PARTITION_SIZE)};
    return new InnerVectorNode<>(mutator, content, InnerVectorNode.EMPTY_INT_ARRAY);
  }

  /**
   * Inner node of the tree. An empty {@code cumulativeSizes} array marks a <em>Regular</em> node:
   * every child but the last holds exactly {@code childCapacity(shift)} elements, and {@link
   * #locateChild(int, int)} finds a slot by bit-shift. A non-empty array marks a <em>Relaxed</em>
   * node: entry {@code i} is the element count of children {@code 0} to {@code i}, excluding the
   * last child. Its end is the size of the node.
   */
  static final class InnerVectorNode<K> extends AbstractVectorNode<K> {

    /** Size table of every Regular node. Sharing one array is safe because it has no elements. */
    static final int[] EMPTY_INT_ARRAY = new int[0];

    private final AtomicReference<Thread> mutator;
    final AbstractVectorNode[] content;
    // Interior boundaries only. The caller already knows the subtree total.
    final int[] cumulativeSizes;
    private final boolean borrowedSizes;
    private int hash;
    // A chain of zero hashes must not reopen an entire shared subtree.
    private boolean hashIsZero;

    InnerVectorNode(AbstractVectorNode[] content, int[] cumulativeSizes) {
      this(null, content, cumulativeSizes);
    }

    InnerVectorNode(
        AtomicReference<Thread> mutator, AbstractVectorNode[] content, int[] cumulativeSizes) {
      this(mutator, content, interior(content.length, cumulativeSizes), false);
    }

    // Callers pass no ends for a Regular node, or one end per child. The node keeps only the
    // interior cuts, because the last end is the size of the node.
    private static int[] interior(int childCount, int[] ends) {
      if (ends.length == 0) {
        return EMPTY_INT_ARRAY;
      }
      if (ends.length != childCount) {
        throw new IllegalStateException("Expected one end per child");
      }
      return childCount == 1 ? EMPTY_INT_ARRAY : java.util.Arrays.copyOf(ends, childCount - 1);
    }

    static <K> InnerVectorNode<K> withCuts(
        AtomicReference<Thread> mutator, AbstractVectorNode[] content, int[] cuts) {
      return new InnerVectorNode<>(mutator, content, cuts, false);
    }

    // Point updates and rightmost growth leave every interior offset unchanged.
    InnerVectorNode<K> replacePreservingCuts(
        AtomicReference<Thread> token, int slot, AbstractVectorNode<K> child) {
      if (content[slot] == child) {
        return this;
      }
      if (isAllowedToEdit(mutator, token)) {
        content[slot] = child;
        return this;
      }
      final AbstractVectorNode[] next = content.clone();
      next[slot] = child;
      return new InnerVectorNode<>(token, next, cumulativeSizes, token != null && !isRegular());
    }

    private InnerVectorNode(
        AtomicReference<Thread> mutator,
        AbstractVectorNode[] content,
        int[] cumulativeSizes,
        boolean borrowedSizes) {
      if (cumulativeSizes.length != 0 && cumulativeSizes.length != content.length - 1) {
        throw new IllegalStateException(
            "InnerVectorNode size-table arity "
                + cumulativeSizes.length
                + " does not match content arity "
                + content.length);
      }
      if (content.length > BIT_COUNT_OF_INDEX) {
        throw new IllegalStateException(
            "InnerVectorNode arity " + content.length + " exceeds " + BIT_COUNT_OF_INDEX);
      }
      this.mutator = mutator;
      this.content = content;
      this.cumulativeSizes = cumulativeSizes;
      this.borrowedSizes = borrowedSizes;
    }

    boolean isRegular() {
      return cumulativeSizes.length == 0;
    }

    boolean canResize(AtomicReference<Thread> mutator) {
      return !borrowedSizes && isAllowedToEdit(this.mutator, mutator);
    }

    /** A radix slot is exact in a regular node and a lower bound in a relaxed one. */
    int locateChild(int index, int shift) {
      int slot = shift >= Integer.SIZE ? 0 : index >>> shift;
      if (!isRegular()) {
        while (slot < cumulativeSizes.length && cumulativeSizes[slot] <= index) {
          slot++;
        }
      }
      return slot;
    }

    int childOffset(int slot, int shift) {
      // Above the int index width, a regular node can only have slot zero.
      return isRegular() ? slot << shift : slot == 0 ? 0 : cumulativeSizes[slot - 1];
    }

    @Override
    K get(int index, int shift) {
      final int slot = locateChild(index, shift);
      final int childIndex = index - childOffset(slot, shift);
      return (K) content[slot].get(childIndex, shift - BIT_PARTITION_SIZE);
    }

    @Override
    AbstractVectorNode<K> update(AtomicReference<Thread> mutator, int index, K item, int shift) {
      final int slot = locateChild(index, shift);
      final int childIndex = index - childOffset(slot, shift);
      final AbstractVectorNode<K> currentChild = (AbstractVectorNode<K>) content[slot];
      final AbstractVectorNode<K> newChild =
          currentChild.update(mutator, childIndex, item, shift - BIT_PARTITION_SIZE);
      return replacePreservingCuts(mutator, slot, newChild);
    }

    @Override
    long elementsHashCode(int size, int shift) {
      final int cached = hash;
      if (cached != 0 || hashIsZero) {
        return withStability(cached, ALL_STABLE);
      }
      int h = 1;
      long allStable = ALL_STABLE;
      int childStart = 0;
      int powSize = 0;
      int pow = 1;
      final int lastSlot = content.length - 1;
      for (int slot = 0; slot <= lastSlot; slot++) {
        final int childEnd = slot == lastSlot ? size : childOffset(slot + 1, shift);
        final int childSize = childEnd - childStart;
        if (childSize != powSize) {
          pow = pow31(childSize);
          powSize = childSize;
        }
        final long childHash =
            content[slot].elementsHashCode(childSize, shift - BIT_PARTITION_SIZE);
        h = (h - 1) * pow + (int) childHash;
        allStable &= childHash;
        childStart = childEnd;
      }
      if (allStable != 0) {
        if (h == 0) {
          hashIsZero = true;
        } else {
          hash = h;
        }
      }
      return withStability(h, allStable);
    }

    @Override
    boolean hasCachedHashCode() {
      return hash != 0 || hashIsZero;
    }

    @Override
    int checkInvariants(int remainingDepth) {
      if (remainingDepth <= 0) {
        throw new IllegalStateException("expected leaf at remainingDepth 0, got InnerVectorNode");
      }
      if (content.length < 1 || content.length > BIT_COUNT_OF_INDEX) {
        throw new IllegalStateException(
            "inner-node arity " + content.length + " out of [1, " + BIT_COUNT_OF_INDEX + "]");
      }
      final int shift = remainingDepth * BIT_PARTITION_SIZE;
      if (cumulativeSizes.length == 0) {
        // Bit-shift navigation needs every child but the last to hold childCapacity(shift)
        // elements.
        final int fullChildSize = childCapacity(shift);
        int total = 0;
        for (int i = 0; i < content.length; i++) {
          final int childSize =
              ((AbstractVectorNode<?>) content[i]).checkInvariants(remainingDepth - 1);
          if (i < content.length - 1 && childSize != fullChildSize) {
            throw new IllegalStateException(
                "Regular non-last child at slot "
                    + i
                    + " has size "
                    + childSize
                    + " != expected "
                    + fullChildSize);
          }
          total += childSize;
        }
        return total;
      }
      if (cumulativeSizes.length != content.length - 1) {
        throw new IllegalStateException(
            "size table arity mismatch: cumulativeSizes.length="
                + cumulativeSizes.length
                + " vs content.length="
                + content.length);
      }
      int previousOffset = 0;
      int total = 0;
      for (int i = 0; i < content.length; i++) {
        final AbstractVectorNode<?> child = (AbstractVectorNode<?>) content[i];
        final int childSize = child.checkInvariants(remainingDepth - 1);
        total += childSize;
        if (i == cumulativeSizes.length) {
          break;
        }
        final int cumulative = cumulativeSizes[i];
        if (cumulative <= previousOffset && childSize > 0) {
          throw new IllegalStateException("size table not monotonic at " + i);
        }
        if (cumulative != total) {
          throw new IllegalStateException(
              "size table mismatch at "
                  + i
                  + ": cumulativeSizes[i]="
                  + cumulative
                  + " expected "
                  + total);
        }
        previousOffset = cumulative;
      }
      return total;
    }
  }

  // The edit changes the buffer width, never the tree spans.
  // Descend with the replacement on delete, return with the carry on insert.
  static final class EdgeTransfer<K> {
    final boolean left;
    final boolean insert;
    final AtomicReference<Thread> token;
    Object carry;

    EdgeTransfer(boolean left, boolean insert, AtomicReference<Thread> token, Object carry) {
      this.left = left;
      this.insert = insert;
      this.token = token;
      this.carry = carry;
    }

    // Negative means the general edit must handle it. By the half-full contract, a non-root row
    // that is not on a pending edge holds at least 256 values.
    static int distance(boolean left, boolean insert, int width, int before, int after) {
      final int distance = left ? before : after;
      return distance > 2 * BIT_COUNT_OF_INDEX
              || (insert ? width == BIT_COUNT_OF_INDEX : width == 0)
          ? -1
          : distance;
    }

    AbstractVectorNode<K> shift(AbstractVectorNode<K> node, int level, int distance) {
      if (distance == 0) {
        return node;
      }
      if (level == 0) {
        return leaf((ContentVectorNode<K>) node, distance);
      }
      InnerVectorNode<K> inner = (InnerVectorNode<K>) node;
      final int start = left ? 0 : inner.content.length - 1;
      if (level > BIT_PARTITION_SIZE) {
        final AbstractVectorNode<K> child =
            shift(inner.content[start], level - BIT_PARTITION_SIZE, distance);
        return child == null ? null : inner.replacePreservingCuts(token, start, child);
      }

      // A row on the pending edge can be short. Check it before writing anything.
      if (distance > inner.content.length * (BIT_COUNT_OF_INDEX / 2)) {
        final int last = inner.content.length - 1;
        final int span =
            inner.childOffset(last, level)
                + ((ContentVectorNode<K>) inner.content[last]).content.length;
        if (distance > span) {
          return null;
        }
      }
      if (!isAllowedToEdit(inner.mutator, token)) {
        inner =
            new InnerVectorNode<>(
                token,
                inner.content.clone(),
                inner.cumulativeSizes,
                token != null && !inner.isRegular());
      }
      row(inner.content, start, distance);
      return inner;
    }

    private void row(AbstractVectorNode<K>[] leaves, int slot, int remaining) {
      final ContentVectorNode<K> src = (ContentVectorNode<K>) leaves[slot];
      final int count = Math.min(src.content.length, remaining);
      if (!insert) {
        leaves[slot] = leaf(src, count);
      }
      if (count < remaining) {
        row(leaves, slot + (left ? 1 : -1), remaining - count);
      }
      if (insert) {
        leaves[slot] = leaf(src, count);
      }
    }

    private ContentVectorNode<K> leaf(ContentVectorNode<K> src, int count) {
      final ContentVectorNode<K> dst =
          isAllowedToEdit(src.mutator, token)
              ? src
              : new ContentVectorNode<>(
                  token, java.util.Arrays.copyOf(src.content, src.content.length, Object[].class));
      final Object[] items = dst.content;
      final int lo = left ? 0 : items.length - count;
      final int hi = lo + count - 1;
      final int send = insert == left ? lo : hi;
      final int receive = insert == left ? hi : lo;
      final Object displaced = items[send];
      if (insert == left) {
        System.arraycopy(items, lo + 1, items, lo, count - 1);
      } else {
        System.arraycopy(items, lo, items, lo + 1, count - 1);
      }
      items[receive] = carry;
      carry = displaced;
      return dst;
    }
  }

  static final class ContentVectorNode<K> extends AbstractVectorNode<K> {

    private final AtomicReference<Thread> mutator;
    final Object[] content;
    private int hash;

    ContentVectorNode(Object[] content) {
      this(null, content);
    }

    ContentVectorNode(AtomicReference<Thread> mutator, Object[] content) {
      if (content.length > BIT_COUNT_OF_INDEX) {
        throw new IllegalStateException(
            "ContentVectorNode arity " + content.length + " exceeds " + BIT_COUNT_OF_INDEX);
      }
      this.mutator = mutator;
      this.content = content;
    }

    @Override
    K get(int index, int shift) {
      final int blockRelativeIndex = index & BIT_PARTITION_MASK;
      return (K) content[blockRelativeIndex];
    }

    @Override
    AbstractVectorNode<K> update(AtomicReference<Thread> mutator, int index, K item, int shift) {
      final int blockRelativeIndex = index & BIT_PARTITION_MASK;
      if (content[blockRelativeIndex] == item) {
        return this;
      }
      if (isAllowedToEdit(this.mutator, mutator)) {
        content[blockRelativeIndex] = item;
        return this;
      }
      final Object[] dst = new Object[content.length];
      System.arraycopy(content, 0, dst, 0, content.length);
      dst[blockRelativeIndex] = item;
      return new ContentVectorNode<>(mutator, dst);
    }

    @Override
    long elementsHashCode(int size, int shift) {
      final int cached = hash;
      if (cached != 0) {
        return withStability(cached, ALL_STABLE);
      }
      final long hashed = hashElements(1, content);
      if ((hashed & ALL_STABLE) != 0) {
        hash = (int) hashed;
      }
      return hashed;
    }

    @Override
    boolean hasCachedHashCode() {
      return hash != 0;
    }

    @Override
    int checkInvariants(int remainingDepth) {
      if (remainingDepth != 0) {
        throw new IllegalStateException(
            "expected InnerVectorNode at remainingDepth "
                + remainingDepth
                + ", got ContentVectorNode");
      }
      if (content.length < 1 || content.length > BIT_COUNT_OF_INDEX) {
        throw new IllegalStateException(
            "tree-leaf size " + content.length + " out of [1, " + BIT_COUNT_OF_INDEX + "]");
      }
      return content.length;
    }
  }

  /**
   * Walks the head, tree leaves and tail as successive array segments. O(log n) to position on the
   * first step, then amortised O(1) per step in a one-directional traversal. Array slot zero maps
   * to vector index {@code base}, negative for a right-aligned head.
   */
  static class TrieListIterator<K> implements java.util.ListIterator<K> {

    private final Object[] head;
    private final int headOffset;
    private final int headLength;
    private AbstractVectorNode<K> root;
    private final int shift;
    private final int depth; // 0 when root is a single leaf or empty
    private final Object[] tail;
    private final int tailStart;
    private final int length;

    private final AbstractVectorNode<K>[] parents;
    private final int[] indices;

    // The cursor is a gap in the current array. An empty array forces
    // positioning on the first step, in either direction.
    private Object[] segment = EMPTY_ARRAY;
    private int base;

    int cursor;

    TrieListIterator(
        Object[] head,
        int headOffset,
        int headLength,
        AbstractVectorNode<K> root,
        int shift,
        int treeLength,
        Object[] tail,
        int length,
        int startIndex) {
      this.head = head;
      this.headOffset = headOffset;
      this.headLength = headLength;
      this.root = root;
      this.shift = shift;
      this.depth = shift / BIT_PARTITION_SIZE;
      this.tail = tail;
      this.tailStart = headLength + treeLength;
      this.length = length;
      this.parents = (AbstractVectorNode<K>[]) new AbstractVectorNode[depth];
      this.indices = new int[depth];
      this.cursor = startIndex;
      this.base = startIndex;
    }

    // An update replaces only the root; shift, lengths, head and tail stay valid.
    final void retarget(AbstractVectorNode<K> newRoot) {
      root = newRoot;
      java.util.Arrays.fill(parents, null);
      segment = EMPTY_ARRAY;
      base = cursor;
    }

    private static int innerArity(AbstractVectorNode<?> inner) {
      return ((InnerVectorNode<?>) inner).content.length;
    }

    private static <K> AbstractVectorNode<K> innerChild(AbstractVectorNode<K> inner, int slot) {
      return (AbstractVectorNode<K>) ((InnerVectorNode<K>) inner).content[slot];
    }

    private void seekToLeafContaining(int treeIndex) {
      AbstractVectorNode<K> node = root;
      int currentShift = shift;
      int leafBase = 0;
      for (int level = 0; level < depth; level++) {
        parents[level] = node;
        final int relativeIndex = treeIndex - leafBase;
        final InnerVectorNode<K> inner = (InnerVectorNode<K>) node;
        final int slot = inner.locateChild(relativeIndex, currentShift);
        final int childBase = inner.childOffset(slot, currentShift);
        indices[level] = slot;
        leafBase += childBase;
        node = (AbstractVectorNode<K>) inner.content[slot];
        currentShift -= BIT_PARTITION_SIZE;
      }
      segment = ((ContentVectorNode<K>) node).content;
      base = headLength + leafBase;
    }

    private void move(int index, boolean forward) {
      if (index < headLength) {
        segment = head;
        base = -headOffset;
      } else if (index >= tailStart) {
        segment = tail;
        base = tailStart;
      } else if ((forward ? index == headLength : cursor == tailStart)
          && depth > 0
          && parents[depth - 1] != null) {
        // Crossing a buffer does not invalidate the path to the adjacent leaf.
        final AbstractVectorNode<K> leaf = innerChild(parents[depth - 1], indices[depth - 1]);
        segment = ((ContentVectorNode<K>) leaf).content;
        base = forward ? headLength : tailStart - segment.length;
      } else if (forward && index == headLength) {
        descendLeft(root, 0);
        base = headLength;
      } else if (segment.length == 0 || (!forward && cursor == tailStart)) {
        seekToLeafContaining(index - headLength);
      } else if (forward) {
        advanceToNextLeaf();
      } else {
        retreatToPreviousLeaf();
      }
    }

    private void advanceToNextLeaf() {
      final int oldLeafLength = segment.length;
      int level = depth - 1;
      while (level >= 0 && indices[level] + 1 >= innerArity(parents[level])) {
        level--;
      }
      assert level >= 0;
      indices[level]++;
      descendLeft(innerChild(parents[level], indices[level]), level + 1);
      base += oldLeafLength;
    }

    private void descendLeft(AbstractVectorNode<K> node, int level) {
      for (int l = level; l < depth; l++) {
        parents[l] = node;
        indices[l] = 0;
        node = innerChild(node, 0);
      }
      segment = ((ContentVectorNode<K>) node).content;
    }

    private void retreatToPreviousLeaf() {
      int level = depth - 1;
      while (level >= 0 && indices[level] == 0) {
        level--;
      }
      assert level >= 0;
      indices[level]--;
      AbstractVectorNode<K> node = innerChild(parents[level], indices[level]);
      for (int l = level + 1; l < depth; l++) {
        parents[l] = node;
        final int lastSlot = innerArity(node) - 1;
        indices[l] = lastSlot;
        node = innerChild(node, lastSlot);
      }
      segment = ((ContentVectorNode<K>) node).content;
      base -= segment.length;
    }

    @Override
    public boolean hasNext() {
      return cursor < length;
    }

    @Override
    public boolean hasPrevious() {
      return cursor > 0;
    }

    @Override
    public int nextIndex() {
      return cursor;
    }

    @Override
    public int previousIndex() {
      return cursor - 1;
    }

    @Override
    public K next() {
      if (cursor >= length) {
        throw new java.util.NoSuchElementException();
      }
      if (cursor - base == segment.length) {
        move(cursor, true);
      }
      return (K) segment[cursor++ - base];
    }

    @Override
    public K previous() {
      if (cursor <= 0) {
        throw new java.util.NoSuchElementException();
      }
      if (cursor == base) {
        move(cursor - 1, false);
      }
      return (K) segment[--cursor - base];
    }

    @Override
    public void set(K element) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void add(K element) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void remove() {
      throw new UnsupportedOperationException();
    }
  }

  /**
   * Position of a leaf for leaf-by-leaf traversal: {@code leaves} is the child array of the leaf's
   * parent, {@code slot} the leaf's index in it, and {@code leafBase} the tree index of its first
   * element. {@link #next} moves to the next sibling and climbs the path only at the end of a
   * parent, so a traversal costs amortised O(1) per leaf instead of one descent per leaf. Both
   * {@code next} and {@link #nextLeaves} expect {@code position} to be the tree index right after
   * the current leaf.
   */
  static final class LeafCursor {

    AbstractVectorNode<?>[] leaves;
    int slot;
    int leafBase;
    private AbstractVectorNode<?>[][] path;
    private int[] slots;
    private int depth;

    void seek(AbstractVectorNode<?> root, int shift, int position) {
      depth = shift / BIT_PARTITION_SIZE;
      if (depth == 0) {
        leaves = new AbstractVectorNode<?>[] {root};
        slot = 0;
        leafBase = 0;
        return;
      }
      if (slots == null || slots.length < depth) {
        path = new AbstractVectorNode<?>[depth][];
        slots = new int[depth];
      }
      AbstractVectorNode<?> node = root;
      int residue = position;
      int currentShift = shift;
      for (int level = 0; level < depth; level++) {
        final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
        final int slot = inner.locateChild(residue, currentShift);
        residue -= inner.childOffset(slot, currentShift);
        path[level] = inner.content;
        slots[level] = slot;
        node = inner.content[slot];
        currentShift -= BIT_PARTITION_SIZE;
      }
      leaves = path[depth - 1];
      slot = slots[depth - 1];
      leafBase = position - residue;
    }

    Object[] leaf() {
      return ((ContentVectorNode<?>) leaves[slot]).content;
    }

    void next(AbstractVectorNode<?> root, int shift, int position) {
      leafBase = position;
      if (++slot == leaves.length) {
        nextLeaves(root, shift, position);
      }
    }

    void nextLeaves(AbstractVectorNode<?> root, int shift, int position) {
      int level = depth - 2;
      while (level >= 0 && slots[level] + 1 >= path[level].length) {
        level--;
      }
      // Without a next child at any level the path is stale: a transient's tree changed under
      // it. Seek again; the caller then fails fast on the change.
      if (level < 0) {
        seek(root, shift, position);
        return;
      }
      AbstractVectorNode<?> node = path[level][++slots[level]];
      for (level++; level < depth; level++) {
        final AbstractVectorNode<?>[] children = ((InnerVectorNode<?>) node).content;
        path[level] = children;
        slots[level] = 0;
        node = children[0];
      }
      leaves = path[depth - 1];
      slot = 0;
      leafBase = position;
    }
  }

  /**
   * The elements of a vector or a transient builder that {@link #elementsEqual} has not reached
   * yet. An open parent stores just the index of its next child. Only the current subtree or array
   * range participates in the comparison.
   */
  static final class SegmentWalk {

    private final Object[] segments;
    private final int[] starts;
    private final int[] shifts;
    private final int[] sizes;
    private int top = -1;
    private final TransientRelaxedVector<?> builder;
    private final int expectedModCount;
    private final int expectedTreeEdits;
    private final Object expectedEditEpoch;

    SegmentWalk(
        Object[] head,
        int headStart,
        int headLength,
        AbstractVectorNode<?> root,
        int shift,
        int treeLength,
        Object[] tail,
        int tailLength,
        TransientRelaxedVector<?> builder,
        int expectedModCount,
        int expectedTreeEdits) {
      this.builder = builder;
      this.expectedModCount = expectedModCount;
      this.expectedTreeEdits = expectedTreeEdits;
      this.expectedEditEpoch = builder == null ? null : builder.editEpoch;
      // Initially head, root and tail; later tail, one frame per level and the current leaf.
      final int capacity = Math.max(3, shift / BIT_PARTITION_SIZE + 2);
      segments = new Object[capacity];
      starts = new int[capacity];
      shifts = new int[capacity];
      sizes = new int[capacity];
      push(tail, 0, 0, tailLength);
      push(root, 0, shift, treeLength);
      push(head, headStart, 0, headLength);
    }

    static boolean elementsEqual(SegmentWalk left, SegmentWalk right) {
      while (left.top >= 0) {
        final Object leftSegment = left.segments[left.top];
        final Object rightSegment = right.segments[right.top];
        final int leftSize = left.sizes[left.top];
        final int rightSize = right.sizes[right.top];
        final int count = Math.min(leftSize, rightSize);
        final boolean leftIsSlice = leftSegment instanceof Object[];
        final boolean rightIsSlice = rightSegment instanceof Object[];
        // Both walks advance by the same count, so both tops start at the same index.
        if (leftSegment == rightSegment && left.starts[left.top] == right.starts[right.top]) {
          left.skip(count);
          right.skip(count);
        } else if (leftIsSlice && rightIsSlice) {
          final int leftStart = left.starts[left.top];
          final int rightStart = right.starts[right.top];
          if (left.builder == null && right.builder == null) {
            if (!java.util.Arrays.equals(
                (Object[]) leftSegment,
                leftStart,
                leftStart + count,
                (Object[]) rightSegment,
                rightStart,
                rightStart + count)) {
              return false;
            }
          } else {
            // A callback can shift entries in place. Check before reading the next pair.
            for (int i = 0; i < count; i++) {
              final boolean same =
                  java.util.Objects.equals(
                      ((Object[]) leftSegment)[leftStart + i],
                      ((Object[]) rightSegment)[rightStart + i]);
              left.checkForComodification();
              right.checkForComodification();
              if (!same) {
                return false;
              }
            }
          }
          left.skip(count);
          right.skip(count);
        } else {
          if (!leftIsSlice && !rightIsSlice && leftSize == rightSize) {
            // Both walks enter at the same element. Skip shared leading children
            // without opening them. Leave a child on each side for open().
            final AbstractVectorNode<?>[] leftChildren = ((InnerVectorNode<?>) leftSegment).content;
            final AbstractVectorNode<?>[] rightChildren =
                ((InnerVectorNode<?>) rightSegment).content;
            int sharedChildren = 0;
            final int limit = Math.min(leftChildren.length, rightChildren.length) - 1;
            while (sharedChildren < limit
                && leftChildren[sharedChildren] == rightChildren[sharedChildren]) {
              sharedChildren++;
            }
            left.starts[left.top] = sharedChildren;
            right.starts[right.top] = sharedChildren;
          }
          if (!leftIsSlice && (rightIsSlice || leftSize >= rightSize)) {
            left.open();
          }
          if (!rightIsSlice && (leftIsSlice || rightSize >= leftSize)) {
            right.open();
          }
        }
      }
      return true;
    }

    private void checkForComodification() {
      if (builder != null) {
        builder.checkForComodification(expectedModCount, expectedTreeEdits, expectedEditEpoch);
      }
    }

    private void push(Object segment, int start, int shift, int size) {
      if (size == 0) {
        return;
      }
      top++;
      // Expose the leaf array directly. Shared leaves still compare by array identity.
      segments[top] =
          segment instanceof ContentVectorNode ? ((ContentVectorNode<?>) segment).content : segment;
      starts[top] = start;
      shifts[top] = shift;
      sizes[top] = size;
    }

    private void skip(int count) {
      if (count == sizes[top]) {
        segments[top--] = null;
        if (top >= 0 && starts[top] != 0 && segments[top] instanceof InnerVectorNode) {
          open();
        }
      } else {
        starts[top] += count;
        sizes[top] -= count;
      }
    }

    private void open() {
      final InnerVectorNode<?> inner = (InnerVectorNode<?>) segments[top];
      final int shift = shifts[top];
      final int slot = starts[top];
      final int start = inner.childOffset(slot, shift);
      final int end;
      if (slot + 1 == inner.content.length) {
        end = sizes[top];
        top--; // Reuse the parent slot for its last child.
      } else {
        starts[top] = slot + 1;
        end = inner.childOffset(slot + 1, shift);
      }
      push(inner.content[slot], 0, shift - BIT_PARTITION_SIZE, end - start);
    }
  }

  /**
   * Spliterator over the index range {@code [index, fence)} of a vector. {@code tryAdvance} steps a
   * {@link TrieListIterator}; {@code forEachRemaining} walks the tree leaf by leaf with a {@link
   * LeafCursor} and drops that iterator, whose position it no longer matches.
   */
  static final class TrieSpliterator<K> implements java.util.Spliterator<K> {

    private final Object[] head;
    private final AbstractVectorNode<K> root;
    private final int shift;
    private final int treeLength;
    private final Object[] tail;
    private final int fence;
    private int index;
    private TrieListIterator<K> cursor;

    TrieSpliterator(
        Object[] head,
        AbstractVectorNode<K> root,
        int shift,
        int treeLength,
        Object[] tail,
        int index,
        int fence) {
      this.head = head;
      this.root = root;
      this.shift = shift;
      this.treeLength = treeLength;
      this.tail = tail;
      this.index = index;
      this.fence = fence;
    }

    private TrieListIterator<K> cursor() {
      if (cursor == null) {
        cursor =
            new TrieListIterator<>(
                head, 0, head.length, root, shift, treeLength, tail, fence, index);
      }
      return cursor;
    }

    @Override
    public boolean tryAdvance(java.util.function.Consumer<? super K> action) {
      java.util.Objects.requireNonNull(action);
      if (index >= fence) {
        return false;
      }
      final K item = cursor().next();
      index++;
      action.accept(item);
      return true;
    }

    @Override
    public void forEachRemaining(java.util.function.Consumer<? super K> action) {
      java.util.Objects.requireNonNull(action);
      if (index >= fence) {
        return;
      }
      final int end = fence;
      final int headLength = head.length;
      int position = index;
      index = end;
      cursor = null;
      final int headEnd = Math.min(end, headLength);
      while (position < headEnd) {
        action.accept((K) head[position]);
        position++;
      }
      final int treeEnd = Math.min(end - headLength, treeLength);
      position -= headLength;
      if (position < treeEnd) {
        final LeafCursor leafCursor = new LeafCursor();
        leafCursor.seek(root, shift, position);
        AbstractVectorNode<?>[] leaves = leafCursor.leaves;
        int slot = leafCursor.slot;
        int leafBase = leafCursor.leafBase;
        while (true) {
          final Object[] leaf = ((ContentVectorNode<?>) leaves[slot]).content;
          final int stop = Math.min(treeEnd, leafBase + leaf.length);
          while (position < stop) {
            action.accept((K) leaf[position - leafBase]);
            position++;
          }
          if (position >= treeEnd) {
            break;
          }
          leafBase = position;
          if (++slot == leaves.length) {
            leafCursor.nextLeaves(root, shift, position);
            leaves = leafCursor.leaves;
            slot = leafCursor.slot;
            leafBase = leafCursor.leafBase;
          }
        }
      }
      final int tailEnd = end - headLength;
      while (position < tailEnd) {
        action.accept((K) tail[position - treeLength]);
        position++;
      }
    }

    @Override
    public java.util.Spliterator<K> trySplit() {
      final int remaining = fence - index;
      if (remaining < 2) {
        return null;
      }
      final int mid = index + (remaining >>> 1);
      final TrieSpliterator<K> prefix =
          new TrieSpliterator<>(head, root, shift, treeLength, tail, index, mid);
      index = mid;
      cursor = null;
      return prefix;
    }

    @Override
    public long estimateSize() {
      return fence - index;
    }

    @Override
    public int characteristics() {
      return ORDERED | SIZED | SUBSIZED | IMMUTABLE;
    }
  }

  /**
   * Transient builder. {@code pushBack} and {@code pushFront} write into 32-element tail and head
   * buffers in place. A full buffer enters the tree as one leaf at the right or left edge ({@link
   * #flushTail}, {@link #flushHead}). Nodes made this way carry the builder's mutator, so later
   * updates, flushes at either end and edge transfers can write them in place. {@code update} and
   * edge transfers copy each node that the builder does not own and tag the copy. An {@code update}
   * with the same element already at the index copies nothing. The builder has at most one pending
   * edge. A flush at the opposite end seals it first. So does an {@code insertAt} or {@code delete}
   * that {@link ClosedRepair} handles. {@code freeze} seals it only in the vector that it
   * publishes, leaves the live tree unchanged and then revokes the builder. An edge transfer moves
   * one element between the tree and a buffer, and shifts at most 64 tree elements by one slot. It
   * changes no child sizes and needs no repair.
   *
   * <p>Iterators and spliterators read the live builder ({@link LiveIterator}, {@link
   * LiveSpliterator}). Its {@code hashCode} must not use the hash codes that nodes cache. After
   * {@code insertAt} or {@code delete}, a node without an owner can sit above nodes that {@code
   * update} writes in place.
   */
  static final class TransientRelaxedVector<K> extends java.util.AbstractList<K>
      implements Vector.Transient<K>, java.util.RandomAccess {

    private enum Edge {
      HEAD,
      TAIL
    }

    private Edge pending;
    // vector it was opened on; null once changed
    private PersistentRelaxedVector<K> unchangedSource;
    // Each end can share its source array on freeze until the first write to that end.
    private Object[] originalHead;
    private Object[] originalTail;
    private Object[] headBuffer; // 0 or 32 slots; the head fills it from the end
    private int headLength;
    private AbstractVectorNode<K> root;
    private int shift;
    private int length;
    private Object[] tailBuffer; // capacity always == BIT_COUNT_OF_INDEX
    private int tailLength;
    private final AtomicReference<Thread> mutator;
    private int treeEdits; // tree writes by update; modCount counts structural changes only
    // A counter can return to a value held by a live cursor. Allocate a new identity only
    // on wrap. Tree writes invalidate cached paths, but not views of the same index range.
    private Object editEpoch;
    private Object structureEpoch;

    TransientRelaxedVector(PersistentRelaxedVector<K> snapshot) {
      this.unchangedSource = snapshot;
      originalHead = snapshot.head;
      originalTail = snapshot.tail;
      installHead(snapshot.head);
      this.root = snapshot.root;
      this.shift = snapshot.shift;
      this.length = snapshot.length;
      this.tailBuffer = new Object[BIT_COUNT_OF_INDEX];
      System.arraycopy(snapshot.tail, 0, this.tailBuffer, 0, snapshot.tail.length);
      this.tailLength = snapshot.tail.length;
      this.mutator = new AtomicReference<>(Thread.currentThread());
    }

    private void installHead(Object[] head) {
      if (head.length == 0) {
        headBuffer = EMPTY_ARRAY;
      } else {
        headBuffer = new Object[BIT_COUNT_OF_INDEX];
        System.arraycopy(head, 0, headBuffer, BIT_COUNT_OF_INDEX - head.length, head.length);
      }
      headLength = head.length;
    }

    private int headOffset() {
      return headBuffer.length - headLength;
    }

    private Object[] headForFreeze() {
      if (originalHead != null) {
        return originalHead;
      }
      if (headLength == BIT_COUNT_OF_INDEX) {
        return headBuffer;
      }
      if (headLength == 0) {
        return EMPTY_ARRAY;
      }
      return java.util.Arrays.copyOfRange(headBuffer, headOffset(), headBuffer.length);
    }

    private Object[] tailForFreeze() {
      if (originalTail != null) {
        return originalTail;
      }
      if (tailLength == BIT_COUNT_OF_INDEX) {
        return tailBuffer;
      }
      if (tailLength == 0) {
        return EMPTY_ARRAY;
      }
      return java.util.Arrays.copyOf(tailBuffer, tailLength);
    }

    private void requireWritable() {
      final Thread owner = mutator.get();
      if (owner == null) {
        throw new IllegalStateException("Transient already frozen.");
      }
      if (owner != Thread.currentThread()) {
        throw new IllegalStateException("Transient is owned by a different thread");
      }
    }

    @Override
    public int size() {
      return length;
    }

    @Override
    public boolean isEmpty() {
      return length == 0;
    }

    @Override
    public boolean contains(Object object) {
      return indexOf(object) >= 0;
    }

    @Override
    public K get(int index) {
      if (index < 0 || index >= length) {
        throw new IndexOutOfBoundsException(
            String.format("Index %d out of interval [0,%d)", index, length));
      }
      if (index < headLength) {
        return (K) headBuffer[headOffset() + index];
      }
      final int tailOffset = length - tailLength;
      if (index >= tailOffset) {
        return (K) tailBuffer[index - tailOffset];
      }
      return root.get(index - headLength, shift);
    }

    @Override
    public int indexOf(Object object) {
      return findFirst(
          headBuffer,
          headOffset(),
          headLength,
          root,
          shift,
          length - headLength - tailLength,
          tailBuffer,
          tailLength,
          object,
          this);
    }

    @Override
    public int lastIndexOf(Object object) {
      return findLast(
          headBuffer,
          headOffset(),
          headLength,
          root,
          shift,
          length - headLength - tailLength,
          tailBuffer,
          tailLength,
          object,
          this);
    }

    private boolean checkedEquals(Object probe, Object item) {
      final int expectedModCount = modCount;
      final int expectedTreeEdits = treeEdits;
      final Object expectedEditEpoch = editEpoch;
      final boolean same = java.util.Objects.equals(probe, item);
      checkForComodification(expectedModCount, expectedTreeEdits, expectedEditEpoch);
      return same;
    }

    @Override
    public Object[] toArray() {
      return stream().toArray();
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public <T> T[] toArray(T[] array) {
      return stream().collect(java.util.stream.Collectors.toList()).toArray(array);
    }

    @Override
    public boolean containsAll(java.util.Collection<?> collection) {
      return collection.stream().allMatch(this::contains);
    }

    @Override
    public boolean add(K item) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void add(int index, K item) {
      throw new UnsupportedOperationException();
    }

    @Override
    public K set(int index, K item) {
      throw new UnsupportedOperationException();
    }

    @Override
    public K remove(int index) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean remove(Object object) {
      throw new UnsupportedOperationException();
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public boolean addAll(java.util.Collection<? extends K> collection) {
      throw new UnsupportedOperationException();
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public boolean addAll(int index, java.util.Collection<? extends K> collection) {
      throw new UnsupportedOperationException();
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public boolean removeAll(java.util.Collection<?> collection) {
      throw new UnsupportedOperationException();
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public boolean retainAll(java.util.Collection<?> collection) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void clear() {
      throw new UnsupportedOperationException();
    }

    @Override
    public java.util.List<K> subList(int fromIndex, int toIndex) {
      java.util.Objects.checkFromToIndex(fromIndex, toIndex, length);
      return java.util.Collections.unmodifiableList(new LiveSlice(fromIndex, toIndex));
    }

    // AbstractList's subList checks only modCount. Check the epoch on nested slices too.
    private final class LiveSlice extends java.util.AbstractList<K>
        implements java.util.RandomAccess {
      private final int from;
      private final int to;
      private final int expectedModCount = TransientRelaxedVector.this.modCount;
      private final Object expectedEpoch = structureEpoch;

      LiveSlice(int from, int to) {
        this.from = from;
        this.to = to;
      }

      @Override
      public int size() {
        checkStructure(expectedModCount, expectedEpoch);
        return to - from;
      }

      @Override
      public K get(int index) {
        java.util.Objects.checkIndex(index, size());
        return TransientRelaxedVector.this.get(from + index);
      }

      @Override
      public java.util.List<K> subList(int start, int end) {
        java.util.Objects.checkFromToIndex(start, end, size());
        return new LiveSlice(from + start, from + end);
      }

      @Override
      public java.util.Iterator<K> iterator() {
        return listIterator();
      }

      @Override
      public java.util.ListIterator<K> listIterator(int index) {
        checkStructure(expectedModCount, expectedEpoch);
        // Keep the builder's leaf-by-leaf traversal and let the JDK bound the cursor.
        return TransientRelaxedVector.super.subList(from, to).listIterator(index);
      }
    }

    @Override
    public java.util.Iterator<K> iterator() {
      return new LiveIterator(0);
    }

    @Override
    public void forEach(java.util.function.Consumer<? super K> action) {
      iterator().forEachRemaining(action);
    }

    @Override
    public boolean equals(Object other) {
      if (other == this) {
        return true;
      }
      if (other instanceof PersistentRelaxedVector) {
        final PersistentRelaxedVector<?> that = (PersistentRelaxedVector<?>) other;
        return length == that.length
            && SegmentWalk.elementsEqual(segmentWalk(), that.segmentWalk());
      }
      if (other instanceof TransientRelaxedVector) {
        final TransientRelaxedVector<?> that = (TransientRelaxedVector<?>) other;
        return length == that.length
            && SegmentWalk.elementsEqual(segmentWalk(), that.segmentWalk());
      }
      return super.equals(other);
    }

    private SegmentWalk segmentWalk() {
      return new SegmentWalk(
          headBuffer,
          headOffset(),
          headLength,
          root,
          shift,
          length - headLength - tailLength,
          tailBuffer,
          tailLength,
          this,
          modCount,
          treeEdits);
    }

    private void checkForComodification(
        int expectedModCount, int expectedTreeEdits, Object expectedEditEpoch) {
      if (modCount != expectedModCount
          || treeEdits != expectedTreeEdits
          || editEpoch != expectedEditEpoch) {
        throw new java.util.ConcurrentModificationException();
      }
    }

    private void checkStructure(int expectedModCount, Object expectedEpoch) {
      if (modCount != expectedModCount || structureEpoch != expectedEpoch) {
        throw new java.util.ConcurrentModificationException();
      }
    }

    @Override
    public java.util.ListIterator<K> listIterator() {
      return new LiveIterator(0);
    }

    @Override
    public java.util.ListIterator<K> listIterator(int index) {
      if (index < 0 || index > length) {
        throw new IndexOutOfBoundsException(
            String.format("Index %d out of interval [0,%d]", index, length));
      }
      return new LiveIterator(index);
    }

    @Override
    public java.util.Spliterator<K> spliterator() {
      return new LiveSpliterator(0, -1, 0, null);
    }

    /**
     * Late-binding, fail-fast spliterator over the live builder, like those of {@link
     * java.util.ArrayList}: it binds its fence and the expected {@code modCount} at the first
     * traversal, split or size query, and throws {@link java.util.ConcurrentModificationException}
     * at the next element after a structural change. It sees updates, so it does not report {@code
     * IMMUTABLE}.
     */
    private final class LiveSpliterator implements java.util.Spliterator<K> {

      private int index;
      private int fence;
      private int expectedModCount;
      private Object expectedEpoch;
      private LiveIterator cursor;

      LiveSpliterator(int index, int fence, int expectedModCount, Object expectedEpoch) {
        this.index = index;
        this.fence = fence;
        this.expectedModCount = expectedModCount;
        this.expectedEpoch = expectedEpoch;
      }

      private int fence() {
        if (fence < 0) {
          expectedModCount = modCount;
          expectedEpoch = structureEpoch;
          fence = length;
        }
        return fence;
      }

      private void checkForComodification() {
        checkStructure(expectedModCount, expectedEpoch);
      }

      private LiveIterator cursor() {
        if (cursor == null) {
          checkForComodification();
          cursor = new LiveIterator(index);
        }
        return cursor;
      }

      @Override
      public boolean tryAdvance(java.util.function.Consumer<? super K> action) {
        java.util.Objects.requireNonNull(action);
        if (index >= fence()) {
          return false;
        }
        final K item = cursor().next();
        index++;
        action.accept(item);
        checkForComodification();
        return true;
      }

      @Override
      public void forEachRemaining(java.util.function.Consumer<? super K> action) {
        java.util.Objects.requireNonNull(action);
        final int end = fence();
        if (index >= end) {
          return;
        }
        int position = index;
        index = end;
        cursor = null;
        final LeafCursor leafCursor = new LeafCursor();
        int edits = treeEdits;
        Object epoch = editEpoch;
        while (position < end) {
          final int headLength = TransientRelaxedVector.this.headLength;
          if (position < headLength) {
            final Object[] head = headBuffer;
            final int offset = head.length - headLength;
            final int stop = Math.min(end, headLength);
            while (position < stop) {
              checkForComodification();
              action.accept((K) head[offset + position]);
              position++;
            }
            continue;
          }
          final int tailOffset = length - tailLength;
          if (position >= tailOffset) {
            final Object[] tail = tailBuffer;
            while (position < end) {
              checkForComodification();
              action.accept((K) tail[position - tailOffset]);
              position++;
            }
            break;
          }
          final int treePosition = position - headLength;
          // An update can replace the nodes on the path, so seek again from the current root.
          if (leafCursor.leaves == null || edits != treeEdits || epoch != editEpoch) {
            edits = treeEdits;
            epoch = editEpoch;
            leafCursor.seek(root, shift, treePosition);
          } else {
            leafCursor.next(root, shift, treePosition);
          }
          final Object[] leaf = leafCursor.leaf();
          final int leafStart = headLength + leafCursor.leafBase;
          final int stop = Math.min(end, leafStart + leaf.length);
          while (position < stop && edits == treeEdits && epoch == editEpoch) {
            checkForComodification();
            action.accept((K) leaf[position - leafStart]);
            position++;
          }
        }
        checkForComodification();
      }

      @Override
      public java.util.Spliterator<K> trySplit() {
        final int end = fence();
        final int mid = (index + end) >>> 1;
        if (index >= mid) {
          return null;
        }
        final LiveSpliterator prefix =
            new LiveSpliterator(index, mid, expectedModCount, expectedEpoch);
        index = mid;
        cursor = null;
        return prefix;
      }

      @Override
      public long estimateSize() {
        return fence() - index;
      }

      @Override
      public int characteristics() {
        return ORDERED | SIZED | SUBSIZED;
      }
    }

    /**
     * Fail-fast iterator over the live builder, like that of {@link java.util.AbstractList}. An
     * update can replace the nodes on the walked path without a structural change, so the iterator
     * then retargets to the current root.
     */
    private final class LiveIterator extends TrieListIterator<K> {

      private final int expectedModCount = modCount;
      private final Object expectedStructureEpoch = structureEpoch;
      private int expectedTreeEdits = treeEdits;
      private Object expectedEditEpoch = editEpoch;

      LiveIterator(int index) {
        super(
            headBuffer,
            headOffset(),
            headLength,
            root,
            shift,
            length - headLength - tailLength,
            tailBuffer,
            length,
            index);
      }

      private void checkForChanges() {
        checkStructure(expectedModCount, expectedStructureEpoch);
        if (expectedTreeEdits != treeEdits || expectedEditEpoch != editEpoch) {
          retarget(root);
          expectedTreeEdits = treeEdits;
          expectedEditEpoch = editEpoch;
        }
      }

      @Override
      public boolean hasNext() {
        return cursor != TransientRelaxedVector.this.length;
      }

      @Override
      public void forEachRemaining(java.util.function.Consumer<? super K> action) {
        super.forEachRemaining(action);
        // The last callback may have deleted an element, moving the end onto the cursor.
        checkForChanges();
      }

      @Override
      public K next() {
        checkForChanges();
        return super.next();
      }

      @Override
      public K previous() {
        checkForChanges();
        return super.previous();
      }
    }

    private void structuralChange() {
      if (++modCount == 0) {
        structureEpoch = new Object();
        editEpoch = structureEpoch;
      }
      unchangedSource = null;
    }

    @Override
    public boolean pushBack(K item) {
      requireWritable();
      final int newLength = Math.incrementExact(length);
      if (tailLength == BIT_COUNT_OF_INDEX) {
        flushTail();
      }
      tailBuffer[tailLength++] = item;
      if (originalTail != null) {
        originalTail = null;
      }
      length = newLength;
      structuralChange();
      return true;
    }

    private void flushTail() {
      if (tailLength != BIT_COUNT_OF_INDEX) {
        throw new IllegalStateException(
            "flushTail called with partial tail (length=" + tailLength + ")");
      }
      flush(Edge.TAIL, tailBuffer);
      tailBuffer = new Object[BIT_COUNT_OF_INDEX];
      tailLength = 0;
    }

    @Override
    public boolean pushFront(K item) {
      requireWritable();
      final int newLength = Math.incrementExact(length);
      if (headLength == BIT_COUNT_OF_INDEX) {
        flushHead();
      } else if (headBuffer.length == 0) {
        headBuffer = new Object[BIT_COUNT_OF_INDEX];
      }
      headLength++;
      headBuffer[BIT_COUNT_OF_INDEX - headLength] = item;
      if (originalHead != null) {
        originalHead = null;
      }
      length = newLength;
      structuralChange();
      return true;
    }

    private void flushHead() {
      flush(Edge.HEAD, headBuffer);
      headBuffer = new Object[BIT_COUNT_OF_INDEX];
      headLength = 0;
    }

    private void install(RelaxedRebalance.ShiftRoot<K> tree) {
      root = tree.root;
      shift = tree.shift;
    }

    private void sealPending(int treeLength) {
      if (pending != null) {
        install(ClosedRepair.seal(root, shift, treeLength, pending == Edge.TAIL));
        pending = null;
      }
    }

    // The full buffer is still included in length. An end switch matters
    // only when the opposite buffer actually enters the tree.
    private void flush(Edge edge, Object[] buffer) {
      final int size = length - headLength - tailLength;
      if (pending != edge) {
        sealPending(size);
      }
      // The new leaf and spine nodes carry the builder's mutator, so later updates and flushes
      // can write them in place.
      if (shift > 0) {
        final InnerVectorNode<K> next =
            RelaxedRebalance.extendRow(
                mutator, (InnerVectorNode<K>) root, shift, size, edge == Edge.TAIL, buffer);
        if (next != null) {
          root = next;
          return;
        }
      }
      final ContentVectorNode<K> leaf = new ContentVectorNode<>(mutator, buffer);
      install(
          edge == Edge.TAIL
              ? RelaxedRebalance.pushLeafAtRight(
                  mutator, root, size, shift, leaf, BIT_COUNT_OF_INDEX)
              : RelaxedRebalance.insertLeafAtLeft(
                  mutator, root, size, shift, leaf, BIT_COUNT_OF_INDEX));
      if (size > 0 && size < BIT_COUNT_OF_INDEX / 2) {
        // The old root leaf, not the incoming packet, is the short child.
        install(ClosedRepair.seal(root, shift, size + BIT_COUNT_OF_INDEX, edge == Edge.HEAD));
      } else if (shift > BIT_PARTITION_SIZE) {
        // Below two inner levels there cannot be a short non-root parent.
        pending = edge;
      }
    }

    @Override
    public boolean update(int index, K item) {
      requireWritable();
      if (index < 0 || index >= length) {
        throw new IndexOutOfBoundsException(
            String.format("Index %d out of interval [0,%d)", index, length));
      }
      if (index < headLength) {
        if (headBuffer[headOffset() + index] != item) {
          headBuffer[headOffset() + index] = item;
          originalHead = null;
          unchangedSource = null;
        }
        return true;
      }
      final int tailOffset = length - tailLength;
      if (index >= tailOffset) {
        if (tailBuffer[index - tailOffset] != item) {
          tailBuffer[index - tailOffset] = item;
          originalTail = null;
          unchangedSource = null;
        }
        return true;
      }
      final AbstractVectorNode<K> newRoot = root.update(mutator, index - headLength, item, shift);
      if (newRoot != root) {
        unchangedSource = null;
      }
      root = newRoot;
      if (++treeEdits == 0) {
        editEpoch = new Object();
      }
      return true;
    }

    // Both buffers are private until freeze. Leave the pending edge unsealed
    // only if the selected row can supply the entire transfer.
    private boolean transfer(int index, int size, boolean insert, K value) {
      if (shift == 0) {
        return false;
      }
      final int before = index + (insert ? 0 : 1);
      final int after = size - index;
      final boolean left = before <= after;
      final int width = left ? headLength : tailLength;
      final int distance = EdgeTransfer.distance(left, insert, width, before, after);
      if (distance < 0) {
        return false;
      }
      final Object carry =
          insert ? value : left ? headBuffer[BIT_COUNT_OF_INDEX - 1] : tailBuffer[0];
      final EdgeTransfer<K> edit = new EdgeTransfer<>(left, insert, mutator, carry);
      final AbstractVectorNode<K> next = edit.shift(root, shift, distance);
      if (next == null) {
        return false;
      }
      root = next;
      if (left) {
        if (insert) {
          originalHead = null;
          if (headBuffer.length == 0) {
            headBuffer = new Object[BIT_COUNT_OF_INDEX];
          }
          final int start = headOffset();
          System.arraycopy(headBuffer, start, headBuffer, start - 1, width);
          headBuffer[BIT_COUNT_OF_INDEX - 1] = edit.carry;
          headLength++;
        } else {
          removeFromHead(width - 1);
        }
      } else if (insert) {
        originalTail = null;
        System.arraycopy(tailBuffer, 0, tailBuffer, 1, width);
        tailBuffer[0] = edit.carry;
        tailLength++;
      } else {
        removeFromTail(0);
      }
      return true;
    }

    @Override
    public boolean insertAt(int index, K item) {
      requireWritable();
      if (index < 0 || index > length) {
        throw new IndexOutOfBoundsException(
            String.format("Index %d out of interval [0,%d]", index, length));
      }
      if (index == 0) {
        return pushFront(item);
      }
      if (index == length) {
        return pushBack(item);
      }
      final int newLength = Math.incrementExact(length);
      final int treeLength = length - headLength - tailLength;
      final int treeIndex = index - headLength;
      if (treeIndex < 0) {
        insertIntoHead(index, item);
      } else if (treeIndex < treeLength) {
        if (!transfer(treeIndex, treeLength, true, item)) {
          sealPending(treeLength);
          install(ClosedRepair.edit(root, shift, treeLength, treeIndex, true, item));
        }
      } else {
        insertIntoTail(treeIndex - treeLength, item);
      }
      length = newLength;
      structuralChange();
      return true;
    }

    private void insertIntoHead(int index, K item) {
      originalHead = null;
      final int offset = BIT_COUNT_OF_INDEX - headLength;
      if (headLength < BIT_COUNT_OF_INDEX) {
        System.arraycopy(headBuffer, offset, headBuffer, offset - 1, index);
        headBuffer[offset - 1 + index] = item;
        headLength++;
        return;
      }
      final Object first = headBuffer[0];
      System.arraycopy(headBuffer, 1, headBuffer, 0, index - 1);
      headBuffer[index - 1] = item;
      flushHead();
      headBuffer[BIT_COUNT_OF_INDEX - 1] = first;
      headLength = 1;
    }

    private void insertIntoTail(int tailIndex, K item) {
      originalTail = null;
      if (tailLength < BIT_COUNT_OF_INDEX) {
        System.arraycopy(tailBuffer, tailIndex, tailBuffer, tailIndex + 1, tailLength - tailIndex);
        tailBuffer[tailIndex] = item;
        tailLength++;
        return;
      }
      final Object last = tailBuffer[BIT_COUNT_OF_INDEX - 1];
      System.arraycopy(
          tailBuffer, tailIndex, tailBuffer, tailIndex + 1, BIT_COUNT_OF_INDEX - 1 - tailIndex);
      tailBuffer[tailIndex] = item;
      flushTail();
      tailBuffer[0] = last;
      tailLength = 1;
    }

    @Override
    public boolean delete(int index) {
      requireWritable();
      if (index < 0 || index >= length) {
        throw new IndexOutOfBoundsException(
            String.format("Index %d out of interval [0,%d)", index, length));
      }
      final int treeLength = length - headLength - tailLength;
      final int tailOffset = length - tailLength;
      if (treeLength > 0
          && (index == 0 && headLength == 0 || index == length - 1 && tailLength == 0)) {
        sealPending(treeLength);
        final boolean left = index == 0;
        final ClosedRepair<K> cut = new ClosedRepair<>();
        final Object[] leaf = cut.pop(root, shift, treeLength, left);
        install(cut.result());
        if (left) {
          originalHead = null;
          headLength = leaf.length - 1;
          if (headBuffer.length == 0) {
            headBuffer = new Object[BIT_COUNT_OF_INDEX];
          }
          System.arraycopy(leaf, 1, headBuffer, headOffset(), headLength);
        } else {
          originalTail = null;
          tailLength = leaf.length - 1;
          System.arraycopy(leaf, 0, tailBuffer, 0, tailLength);
        }
      } else if (index < headLength) {
        removeFromHead(index);
      } else if (index >= tailOffset) {
        removeFromTail(index - tailOffset);
      } else if (!transfer(index - headLength, treeLength, false, null)) {
        sealPending(treeLength);
        install(ClosedRepair.edit(root, shift, treeLength, index - headLength, false, null));
      }
      length--;
      structuralChange();
      return true;
    }

    private void removeFromHead(int index) {
      originalHead = null;
      final int offset = BIT_COUNT_OF_INDEX - headLength;
      System.arraycopy(headBuffer, offset, headBuffer, offset + 1, index);
      headBuffer[offset] = null;
      headLength--;
    }

    private void removeFromTail(int tailIndex) {
      originalTail = null;
      System.arraycopy(
          tailBuffer, tailIndex + 1, tailBuffer, tailIndex, tailLength - tailIndex - 1);
      tailBuffer[--tailLength] = null;
    }

    /** Returns the current root without freezing the builder, for tests. */
    @VisibleForTesting
    AbstractVectorNode<K> peekRoot() {
      return root;
    }

    @Override
    public Vector.Immutable<K> freeze() {
      requireWritable();
      if (unchangedSource != null) {
        mutator.set(null);
        return unchangedSource;
      }
      // Do not change the live root on freeze. Iterators can still reference
      // its original height and may need to retarget after a point update.
      final RelaxedRebalance.ShiftRoot<K> sealed =
          pending == null
              ? null
              : ClosedRepair.seal(
                  root, shift, length - headLength - tailLength, pending == Edge.TAIL);
      // Full buffers transfer directly. Revocation prevents any further writes.
      final Vector.Immutable<K> result =
          new PersistentRelaxedVector<>(
              headForFreeze(),
              sealed == null ? root : sealed.root,
              sealed == null ? shift : sealed.shift,
              length,
              tailForFreeze());
      mutator.set(null);
      return result;
    }
  }
}
