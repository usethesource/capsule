/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import io.usethesource.capsule.BinaryRelation;
import io.usethesource.capsule.Set;
import io.usethesource.capsule.SetMultimap;
import io.usethesource.capsule.annotation.Experimental;

/**
 * Persistent binary relation that keeps a forward and an inverse set multimap. Keys and values can
 * be {@code null}: a {@code null} value of the forward direction is a {@code null} key of the
 * inverse.
 *
 * <p>A relation serializes through the nested proxy class
 * {@code PersistentBidirectionalTrieSetMultimap$SerializationProxy}. The serialized form is
 * {@link Experimental} and can change in any release. The proxy writes the format version 1 as an
 * {@code int}. Then it writes the forward direction in the form of
 * {@link PersistentTrieSetMultimap}: the number of keys, then each key with its values. The stream
 * does not hold the inverse direction. Writing a subclass of this class, or the transient that
 * {@link #asTransient()} returns, throws {@link java.io.NotSerializableException}.
 *
 * <p>Reading builds the forward direction as {@code PersistentTrieSetMultimap} reads it, with the
 * same collapse of equal keys and values. Then it builds the inverse from the forward direction,
 * and the inverse holds the key instances of the forward direction. A relation whose inverse does
 * not match its forward direction reads back with the inverse of its forward direction. The empty
 * relation reads back as a relation of the empty multimaps that
 * {@link PersistentTrieSetMultimap#of()} returns. Reading throws
 * {@link java.io.InvalidObjectException} for a stream that:
 * <ul>
 *   <li>has another format version,
 *   <li>has a negative number of keys, or a key with fewer than one value,
 *   <li>names this class.
 * </ul>
 * Earlier releases wrote streams that name this class. To migrate such a stream, read it with the
 * release that wrote it, then write its content as a {@code java.util} collection.
 *
 * <p>A key or value that refers back to its relation reads back with a reference to the proxy in
 * place of the relation. Reading throws {@link ClassCastException} if the field that holds this
 * reference has a type other than {@code Object} or {@code java.io.Serializable}. If an array
 * holds this reference, reading throws {@link ArrayStoreException} for any other component type.
 *
 * <p>Reading calls {@code hashCode} on each key and each value and can call {@code equals} on
 * them, as {@link java.util.HashMap} does on its keys. These methods can use a field that the
 * stream restores only after the relation, for example in a cycle through the relation. Reading
 * can then throw {@link NullPointerException}, either directly or as the root cause of a
 * {@link RuntimeException}. If the methods do not throw, the values of two keys that are not equal
 * can join under one key. The relation can also fail to find a key, and its {@code equals} method
 * can return {@code false} for a relation with the same entries.
 *
 * <p>Reading {@code n} keys or values with equal hash codes takes time quadratic in {@code n}, as
 * inserting them does. To limit the time to read a stream from an untrusted source, limit the
 * number of bytes that reading takes from it. The time can grow with the square of that limit. A
 * {@link java.io.ObjectInputFilter} can also limit the number of objects or bytes. The filter does
 * not run for strings. So for a relation whose keys and values are strings, the filter can reject
 * the stream only after the whole read.
 */
public class PersistentBidirectionalTrieSetMultimap<K, V> implements
    BinaryRelation.Immutable<K, V>, java.io.Serializable {

  private static final long serialVersionUID = 42L;

  private static final java.io.ObjectStreamField[] serialPersistentFields = {};

  private final SetMultimap.Immutable<K, V> fwd;
  private final SetMultimap.Immutable<V, K> bwd;

  public PersistentBidirectionalTrieSetMultimap(final SetMultimap.Immutable<K, V> fwd,
      final SetMultimap.Immutable<V, K> bwd) {
    this.fwd = fwd;
    this.bwd = bwd;
  }

  private Object writeReplace() {
    return new SerializationProxy(this);
  }

  private void writeObject(java.io.ObjectOutputStream out) throws java.io.IOException {
    throw new java.io.NotSerializableException(getClass().getName());
  }

  private void readObject(java.io.ObjectInputStream in) throws java.io.InvalidObjectException {
    throw releasedFormRejected();
  }

  private void readObjectNoData() throws java.io.InvalidObjectException {
    throw releasedFormRejected();
  }

  private java.io.InvalidObjectException releasedFormRejected() {
    return new java.io.InvalidObjectException("This release cannot read a stream that names the "
        + "class " + getClass().getName() + ". A prior release wrote this stream. Deserialize it "
        + "with the release that serialized it, then write its content as a java.util "
        + "collection.");
  }

  private static final class SerializationProxy implements java.io.Serializable {

    private static final long serialVersionUID = 1L;

    private static final int FORMAT_VERSION = 1;

    private transient BinaryRelation.Immutable<?, ?> relation;

    SerializationProxy(BinaryRelation.Immutable<?, ?> relation) {
      this.relation = relation;
    }

    private void writeObject(java.io.ObjectOutputStream out) throws java.io.IOException {
      out.defaultWriteObject();
      out.writeInt(FORMAT_VERSION);
      PersistentTrieSetMultimap.writeGroups(out, relation.toSetMultimap());
    }

    private void readObject(java.io.ObjectInputStream in)
        throws java.io.IOException, ClassNotFoundException {
      in.defaultReadObject();
      final int version = in.readInt();
      if (version != FORMAT_VERSION) {
        throw new java.io.InvalidObjectException(
            "Unsupported serialized relation format version " + version);
      }
      final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
      PersistentTrieSetMultimap.readGroups(in, builder, "relation");
      if (builder.isEmpty()) {
        relation = PersistentBidirectionalTrieSetMultimap.of();
      } else {
        final SetMultimap.Immutable<Object, Object> forward = builder.freeze();
        relation = new PersistentBidirectionalTrieSetMultimap<>(forward, forward.inverseMap());
      }
    }

    private Object readResolve() {
      return relation;
    }
  }

  public static final <K, V> BinaryRelation.Immutable<K, V> of() {
    /*
     * NOTE: uses default multi-map to create nested forward and backward maps.
     *
     * TODO: make classes of nested multi-maps configurable.
     */
    return new PersistentBidirectionalTrieSetMultimap<K, V>(SetMultimap.Immutable.of(),
        SetMultimap.Immutable.of());
  }

  public static final <K, V> BinaryRelation.Transient<K, V> transientOf() {
    /*
     * NOTE: uses default multi-map to create nested forward and backward maps.
     *
     * TODO: make classes of nested multi-maps configurable.
     */
    return new TransientBidirectionalTrieSetMultimap<K, V>(SetMultimap.Transient.of(),
        SetMultimap.Transient.of());
  }

  private static <K, V> BinaryRelation.Immutable<K, V> wireTuple(K key, V value,
      final BiFunction<K, V, ? extends SetMultimap.Immutable<K, V>> fwdMerger,
      final BiFunction<V, K, ? extends SetMultimap.Immutable<V, K>> bwdMerger) {

    return new PersistentBidirectionalTrieSetMultimap(fwdMerger.apply(key, value),
        bwdMerger.apply(value, key));
  }

  private static <K, V> BinaryRelation.Immutable<K, V> batchWireTuple(K key,
      Set.Immutable<V> values,
      final BiFunction<K, Set.Immutable<V>, ? extends SetMultimap.Immutable<K, V>> fwdMerger,
      final BiFunction<Set.Immutable<V>, K, ? extends SetMultimap.Immutable<V, K>> bwdMerger) {

    return new PersistentBidirectionalTrieSetMultimap(fwdMerger.apply(key, values),
        bwdMerger.apply(values, key));
  }

  @Override
  public BinaryRelation.Immutable<V, K> inverse() {
    return new PersistentBidirectionalTrieSetMultimap<>(bwd, fwd);
  }

  @Override
  public SetMultimap<K, V> toSetMultimap() {
    return fwd;
  }

  @Override
  public int size() {
    return fwd.size();
  }

  @Override
  public int sizeDistinct() {
    return fwd.sizeDistinct();
  }

  @Override
  public boolean isEmpty() {
    return fwd.isEmpty();
  }

  @Override
  public boolean containsKey(Object o) {
    return fwd.containsKey(o);
  }

  @Override
  public boolean containsValue(Object o) {
    /*
     * hash lookup on inverse
     */
    return bwd.containsKey(o);
  }

  @Override
  public boolean containsEntry(Object o0, Object o1) {
    return fwd.containsEntry(o0, o1);
  }

  @Override
  public Set.Immutable<V> get(Object o) {
    return fwd.get(o);
  }

  @Override
  public java.util.Set<K> keySet() {
    return fwd.keySet();
  }

  @Override
  public Collection<V> values() {
    return fwd.values();
  }

  @Override
  public java.util.Set<Map.Entry<K, V>> entrySet() {
    return fwd.entrySet();
  }

  @Override
  public Iterator<K> keyIterator() {
    return fwd.keyIterator();
  }

  @Override
  public Iterator<V> valueIterator() {
    return fwd.valueIterator();
  }

  @Override
  public Iterator<Map.Entry<K, V>> entryIterator() {
    return fwd.entryIterator();
  }

  @Override
  public Iterator<Map.Entry<K, Object>> nativeEntryIterator() throws UnsupportedOperationException {
    return fwd.nativeEntryIterator();
  }

  @Override
  public <T> Iterator<T> tupleIterator(BiFunction<K, V, T> dataConverter) {
    return fwd.tupleIterator(dataConverter);
  }

  @Override
  public <T> Stream<T> tupleStream(BiFunction<K, V, T> dataConverter) {
    return fwd.tupleStream(dataConverter);
  }

  @Override
  public SetMultimap.Immutable<K, V> __put(K key, V value) {
    return wireTuple(key, value, fwd::__put, bwd::__put);
  }

  @Override
  public SetMultimap.Immutable<K, V> __put(K key, Set.Immutable<V> values) {
    throw new UnsupportedOperationException("Map semantic unavailable @ Bidirectional Multi-Map.");
  }

  @Override
  public SetMultimap.Immutable<K, V> __insert(K key, V value) {
    return wireTuple(key, value, fwd::__insert, bwd::__insert);
  }

  /*
   * NOTE: transient counterpart not yet implemented
   */
  @Override
  public SetMultimap.Immutable<K, V> __insert(K key, Set.Immutable<V> values) {
    Objects.requireNonNull(values, "values");
    return batchWireTuple(key, values, fwd::__insert, bwd::__insert);
  }

  @Override
  public SetMultimap.Immutable<K, V> __remove(K key) {
    throw new UnsupportedOperationException("Map semantic unavailable @ Bidirectional Multi-Map.");
  }

  @Override
  public SetMultimap.Immutable<K, V> __remove(K key, V value) {
    return wireTuple(key, value, fwd::__remove, bwd::__remove);
  }

  @Override
  public int hashCode() {
    return fwd.hashCode();
  }

  @Override
  public boolean equals(Object other) {
    return fwd.equals(other);
  }

  @Override
  public String toString() {
    return fwd.toString();
  }

  @Override
  public boolean isTransientSupported() {
    return true;
  }

  @Override
  public BinaryRelation.Transient<K, V> asTransient() {
    return new TransientBidirectionalTrieSetMultimap<K, V>(fwd.asTransient(), bwd.asTransient());
  }
}


class TransientBidirectionalTrieSetMultimap<K, V> implements BinaryRelation.Transient<K, V> {

  private final SetMultimap.Transient<K, V> fwd;
  private transient final SetMultimap.Transient<V, K> bwd;

  public TransientBidirectionalTrieSetMultimap(final SetMultimap.Transient<K, V> fwd,
      final SetMultimap.Transient<V, K> bwd) {
    this.fwd = fwd;
    this.bwd = bwd;
  }

  private static <K, V> boolean wireTransientTuple(K key, V value,
      final BiFunction<K, V, Boolean> fwdMerger, final BiFunction<V, K, Boolean> bwdMerger) {
    boolean fwdResult = fwdMerger.apply(key, value);
    boolean bwdResult = bwdMerger.apply(value, key);
    return fwdResult || bwdResult;
  }

  @Override
  public BinaryRelation.Transient<V, K> inverse() {
    return new TransientBidirectionalTrieSetMultimap<>(bwd, fwd);
  }

  @Override
  public SetMultimap<K, V> toSetMultimap() {
    return fwd;
  }

  @Override
  public int size() {
    return fwd.size();
  }

  @Override
  public int sizeDistinct() {
    return fwd.sizeDistinct();
  }

  @Override
  public boolean isEmpty() {
    return fwd.isEmpty();
  }

  @Override
  public boolean containsKey(Object o) {
    return fwd.containsKey(o);
  }

  @Override
  public boolean containsValue(Object o) {
    /*
     * hash lookup on inverse
     */
    return bwd.containsKey(o);
  }

  @Override
  public boolean containsEntry(Object o0, Object o1) {
    return fwd.containsEntry(o0, o1);
  }

  @Override
  public Set.Immutable<V> get(Object o) {
    return fwd.get(o);
  }

  @Override
  public java.util.Set<K> keySet() {
    return fwd.keySet();
  }

  @Override
  public Collection<V> values() {
    return fwd.values();
  }

  @Override
  public java.util.Set<Map.Entry<K, V>> entrySet() {
    return fwd.entrySet();
  }

  @Override
  public Iterator<K> keyIterator() {
    return fwd.keyIterator();
  }

  @Override
  public Iterator<V> valueIterator() {
    return fwd.valueIterator();
  }

  @Override
  public Iterator<Map.Entry<K, V>> entryIterator() {
    return fwd.entryIterator();
  }

  @Override
  public Iterator<Map.Entry<K, Object>> nativeEntryIterator() throws UnsupportedOperationException {
    return fwd.nativeEntryIterator();
  }

  @Override
  public <T> Iterator<T> tupleIterator(BiFunction<K, V, T> dataConverter) {
    return fwd.tupleIterator(dataConverter);
  }

  @Override
  public <T> Stream<T> tupleStream(BiFunction<K, V, T> dataConverter) {
    return fwd.tupleStream(dataConverter);
  }

  @Override
  public boolean __put(K key, V value) {
    return wireTransientTuple(key, value, fwd::__put, bwd::__put);
  }

  @Override
  public boolean __insert(K key, V value) {
    return wireTransientTuple(key, value, fwd::__insert, bwd::__insert);
  }

  @Override
  public boolean __remove(K key, V value) {
    return wireTransientTuple(key, value, fwd::__remove, bwd::__remove);
  }

  @Override
  public int hashCode() {
    return fwd.hashCode();
  }

  @Override
  public boolean equals(Object other) {
    return fwd.equals(other);
  }

  @Override
  public String toString() {
    return fwd.toString();
  }

  @Override
  public BinaryRelation.Immutable<K, V> freeze() {
    return new PersistentBidirectionalTrieSetMultimap<>(fwd.freeze(), bwd.freeze());
  }
}
