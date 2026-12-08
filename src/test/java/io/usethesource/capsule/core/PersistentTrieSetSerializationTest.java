/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.SerializationStreams.deserialize;
import static io.usethesource.capsule.SerializationStreams.deserializeRecordingClasses;
import static io.usethesource.capsule.SerializationStreams.proxyStream;
import static io.usethesource.capsule.SerializationStreams.serialize;
import static io.usethesource.capsule.SerializationStreams.serializeAs;
import static io.usethesource.capsule.SerializationStreams.streamOfAnObjectWithoutFields;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.SerializationElements.Mutable;
import io.usethesource.capsule.SerializationElements.TransientId;
import io.usethesource.capsule.Set;
import io.usethesource.capsule.generators.CollidableInteger;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamException;
import java.io.Serializable;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.TreeSet;
import org.junit.Test;

public class PersistentTrieSetSerializationTest {

  private static final String PROXY =
      "io.usethesource.capsule.core.PersistentTrieSet$SerializationProxy";

  private static final class ForgedSet implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  private static final class Subclass extends PersistentTrieSet<Object> {
    private static final long serialVersionUID = 1L;

    Subclass() {
      super(((PersistentTrieSet<Object>) PersistentTrieSet.of()).getRootNode(), 0, 0);
    }
  }

  private static final class Holder implements Serializable {
    private static final long serialVersionUID = 1L;
    Object collection;
  }

  private static final class TypedHolder implements Serializable {
    private static final long serialVersionUID = 1L;
    Set.Immutable<?> collection;
  }

  private static final class NamedElement implements Serializable {
    private static final long serialVersionUID = 1L;
    Object collection;
    String name;

    NamedElement(String name) {
      this.name = name;
    }

    @Override
    public int hashCode() {
      return name.hashCode();
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof NamedElement && name.equals(((NamedElement) other).name);
    }
  }

  private static final class Shape {
    final String name;
    final PersistentTrieSet<Object> set;

    Shape(String name, Set.Immutable<?> set) {
      this.name = name;
      this.set = (PersistentTrieSet<Object>) set;
    }
  }

  private static List<Shape> shapes() {
    final List<Shape> shapes = new ArrayList<>();
    shapes.add(new Shape("1 element", PersistentTrieSet.of(42)));
    for (int n : new int[]{2, 31, 32, 33, 1_000, 1 << 16}) {
      shapes.add(new Shape(n + " elements", integers(n)));
    }

    Set.Immutable<Object> thinned = integers(1_000);
    for (int i = 0; i < 1_000; i += 2) {
      thinned = thinned.__remove(i);
    }
    shapes.add(new Shape("500 elements after removals", thinned));

    final Set.Transient<Object> collisions = PersistentTrieSet.transientOf();
    for (String key : new String[]{"Aa", "BB", "AaAa", "AaBB", "BBAa", "BBBB", "x", "y", "z"}) {
      collisions.__insert(key);
    }
    final Shape collisionShape = new Shape("hash collisions", collisions.freeze());
    assertEquals("collision nodes of the collision fixture", 2,
        collisionNodes(collisionShape.set));
    shapes.add(collisionShape);

    final Shape deep = new Shape("deep trie", PersistentTrieSet.of(new CollidableInteger(0, 0),
        new CollidableInteger(1, 1 << 30), new CollidableInteger(2, 0)));
    assertEquals("nodes of the deep fixture", 8, deep.set.getNodeCount());
    assertEquals("collision nodes of the deep fixture", 1, collisionNodes(deep.set));
    shapes.add(deep);

    shapes.add(new Shape("enum constants", PersistentTrieSet.of((Object[]) DayOfWeek.values())));

    final Set.Transient<Object> builder = PersistentTrieSet.transientOf();
    for (int i = 500; i < 1_500; i++) {
      builder.__insert(i);
    }
    final Set.Immutable<Object> overlapping = builder.freeze();
    shapes.add(new Shape("union of two sets", integers(1_000).union(overlapping)));
    shapes.add(new Shape("intersection of two sets", integers(1_000).intersect(overlapping)));
    shapes.add(new Shape("difference of two sets", integers(1_000).__removeAll(thinned)));
    shapes.add(new Shape("union with hash collisions", collisionShape.set.union(
        PersistentTrieSet.of("AaAaAa", "BBBBBB", "AaBBAa", "Aa"))));
    return shapes;
  }

  private static Set.Immutable<Object> integers(int size) {
    final Set.Transient<Object> builder = PersistentTrieSet.transientOf();
    for (int i = 0; i < size; i++) {
      builder.__insert(i);
    }
    return builder.freeze();
  }

  private static int collisionNodes(PersistentTrieSet<?> set) {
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
  public void serializationRoundTripPreservesEmptySingletonIdentity() throws Exception {
    final Set.Immutable<Object> empty = PersistentTrieSet.of();
    assertSame("the empty set read back", empty, deserialize(serialize(empty)));
    assertSame("the empty set read back from the result of removals", empty,
        deserialize(serialize(PersistentTrieSet.of(1).__remove(1))));
  }

  @Test
  public void serializationRoundTripOfEveryShape() throws Exception {
    for (Shape shape : shapes()) {
      final Object read;
      try {
        read = deserialize(serialize(shape.set));
      } catch (java.io.IOException e) {
        throw new AssertionError(shape.name + " reads back", e);
      }
      assertEquals(shape.name + " class", PersistentTrieSet.class, read.getClass());
      final PersistentTrieSet<Object> copy = (PersistentTrieSet<Object>) read;
      assertEquals(shape.name, shape.set, copy);
      assertEquals(shape.name + " size", shape.set.size(), copy.size());
      assertEquals(shape.name + " hash code", shape.set.hashCode(), copy.hashCode());
      assertEquals(shape.name + " iteration order", new ArrayList<>(shape.set),
          new ArrayList<>(copy));
      assertEquals(shape.name + " node count", shape.set.getNodeCount(), copy.getNodeCount());
      assertArrayEquals(shape.name + " arities of the nodes",
          shape.set.arityCombinationsHistogram(), copy.arityCombinationsHistogram());
      for (Object key : shape.set) {
        assertTrue(shape.name + " contains " + key, copy.contains(key));
      }
    }
  }

  @Test
  public void serializedFormIsTheFormatVersionTheSizeAndTheElements() throws Exception {
    final Set.Immutable<String> set = PersistentTrieSet.of("a", "b", "c");
    final byte[] form = proxyStream(PROXY).ints(1, 3)
        .strings(new ArrayList<>(set).toArray(new String[0])).end();
    assertArrayEquals(form, serialize(set));
    assertEquals(set, deserialize(form));

    final byte[] emptyForm = proxyStream(PROXY).ints(1, 0).end();
    assertArrayEquals(emptyForm, serialize(PersistentTrieSet.of()));
    assertSame(PersistentTrieSet.of(), deserialize(emptyForm));
  }

  @Test
  public void serializedFormNamesOnlyTheProxyAndTheElementClasses() throws Exception {
    for (Shape shape : shapes()) {
      final java.util.Set<String> names = new TreeSet<>();
      deserializeRecordingClasses(serialize(shape.set), names);
      final java.util.Set<String> expected = new TreeSet<>();
      expected.add(PROXY);
      for (Object key : shape.set) {
        for (Class<?> c = key.getClass();
            c != String.class && Serializable.class.isAssignableFrom(c); c = c.getSuperclass()) {
          expected.add(c.getName());
        }
      }
      assertEquals(shape.name + " classes in the stream", expected, names);
    }
  }

  @Test
  public void setClassHasNoSerializedFieldsAndKeepsItsSerialVersionUid() {
    final ObjectStreamClass descriptor = ObjectStreamClass.lookup(PersistentTrieSet.class);
    assertEquals("serialized fields of the set class", 0, descriptor.getFields().length);
    assertEquals("serialVersionUID of the set class", 42L, descriptor.getSerialVersionUID());
  }

  @Test
  public void streamWithAnUnknownFormatVersionIsRejected() {
    for (int version : new int[]{Integer.MIN_VALUE, -1, 0, 2}) {
      final byte[] form = proxyStream(PROXY).ints(version, 3).strings("a", "b", "c").end();
      final InvalidObjectException e = assertThrows("format version " + version,
          InvalidObjectException.class, () -> deserialize(form));
      assertEquals("Unsupported serialized set format version " + version, e.getMessage());
    }
  }

  @Test
  public void streamWithANegativeSizeIsRejected() {
    final byte[] form = proxyStream(PROXY).ints(1, -1).end();
    final InvalidObjectException e =
        assertThrows(InvalidObjectException.class, () -> deserialize(form));
    assertEquals("Negative serialized set size -1", e.getMessage());
  }

  @Test
  public void streamWithFewerElementsThanItsSizeIsRejected() {
    final byte[] form = proxyStream(PROXY).ints(1, Integer.MAX_VALUE).strings("a", "b", "c").end();
    assertThrows(ObjectStreamException.class, () -> deserialize(form));
  }

  @Test
  public void streamWithANullElementIsRejected() {
    final byte[] form = proxyStream(PROXY).ints(1, 2).strings("a", null).end();
    final InvalidObjectException e =
        assertThrows(InvalidObjectException.class, () -> deserialize(form));
    assertEquals("Null element in serialized set", e.getMessage());
  }

  @Test
  public void streamWithDuplicateElementsReadsBackWithTheDuplicatesCollapsed() throws Exception {
    final Set.Immutable<Object> read =
        deserialize(proxyStream(PROXY).ints(1, 3).strings("a", "b", "a").end());
    assertEquals(PersistentTrieSet.of("a", "b"), read);
    assertEquals("size", 2, read.size());
    final Set.Immutable<Object> colliding =
        deserialize(proxyStream(PROXY).ints(1, 4).strings("Aa", "BB", "Aa", "BB").end());
    assertEquals(PersistentTrieSet.of("Aa", "BB"), colliding);
    assertEquals("size of the set with colliding elements", 2, colliding.size());
  }

  @Test
  public void setWhoseElementsBecameEqualReadsBackWithThemCollapsed() throws Exception {
    final Mutable first = new Mutable(1, "first");
    final Mutable second = new Mutable(2, "second");
    final Set.Immutable<Object> set = PersistentTrieSet.of(first, second, 3);
    second.id = 1;
    final Set.Immutable<Object> copy = deserialize(serialize(set));
    assertEquals("size of the copy", 2, copy.size());
    assertEquals(PersistentTrieSet.of(new Mutable(1, "probe"), 3), copy);
    assertEquals("the instance that the copy keeps", "first",
        copy.get(new Mutable(1, "probe")).toString());

    final HashSet<Object> hashSet = new HashSet<>();
    hashSet.add(new Mutable(1, "first"));
    final Mutable hashSetSecond = new Mutable(2, "second");
    hashSet.add(hashSetSecond);
    hashSetSecond.id = 1;
    assertEquals("size of the java.util.HashSet read back", 1,
        ((HashSet<?>) deserialize(serialize(hashSet))).size());

    final Set.Immutable<Object> equalAfterReading =
        deserialize(serialize(PersistentTrieSet.of(new TransientId(1), new TransientId(2))));
    assertEquals("size of the copy of elements that are equal after reading", 1,
        equalAfterReading.size());
  }

  @Test
  public void streamThatNamesTheSetClassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedSet(), PersistentTrieSet.class);
    final java.util.Set<String> names = new TreeSet<>();
    final InvalidObjectException e = assertThrows(InvalidObjectException.class,
        () -> deserializeRecordingClasses(forged, names));
    assertTrue(e.getMessage(), e.getMessage().startsWith(
        "This release cannot read a stream that names the class "
            + PersistentTrieSet.class.getName() + "."));
    assertTrue(e.getMessage(), e.getMessage().contains("A prior release wrote this stream"));
    assertEquals("classes in the forged stream",
        java.util.Set.of(PersistentTrieSet.class.getName()), names);
  }

  @Test
  public void streamThatNamesASubclassWithoutTheSetClassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedSet(), Subclass.class);
    final InvalidObjectException e =
        assertThrows(InvalidObjectException.class, () -> deserialize(forged));
    assertTrue(e.getMessage(), e.getMessage().startsWith(
        "This release cannot read a stream that names the class " + Subclass.class.getName()
            + "."));
  }

  @Test
  public void subclassIsNotSerializable() {
    final NotSerializableException e =
        assertThrows(NotSerializableException.class, () -> serialize(new Subclass()));
    assertEquals(Subclass.class.getName(), e.getMessage());
  }

  @Test
  public void streamThatNamesANodeClassIsRejected() throws Exception {
    final String[][] nodes = {
        {"io.usethesource.capsule.core.PersistentTrieSet$BitmapIndexedSetNode",
            "-3014875399258258330"},
        {"io.usethesource.capsule.core.PersistentTrieSet$HashCollisionSetNode",
            "7481304591181515389"}};
    for (String[] node : nodes) {
      final byte[] stream = streamOfAnObjectWithoutFields(node[0], Long.parseLong(node[1]));
      final InvalidClassException e =
          assertThrows(node[0], InvalidClassException.class, () -> deserialize(stream));
      assertEquals(node[0] + "; class invalid for deserialization", e.getMessage());
    }
  }

  @Test
  public void backReferenceFromAnElementReadsAsTheProxy() throws Exception {
    final Holder holder = new Holder();
    final Set.Immutable<Object> set = PersistentTrieSet.of(1, holder, 3);
    holder.collection = set;
    final Object copy = deserialize(serialize(set));
    assertEquals("class of the copy", PersistentTrieSet.class, copy.getClass());
    final Set.Immutable<Object> copiedSet = (Set.Immutable<Object>) copy;
    assertEquals("size of the copy", 3, copiedSet.size());
    assertTrue(copiedSet.contains(1));
    assertTrue(copiedSet.contains(3));
    final Holder copiedHolder = (Holder) copiedSet.stream()
        .filter(Holder.class::isInstance).findFirst().get();
    assertNotSame("the back-reference", copy, copiedHolder.collection);
    assertEquals("class of the back-reference", PROXY,
        copiedHolder.collection.getClass().getName());
  }

  @Test
  public void backReferenceThroughASetTypedFieldIsRejected() {
    final TypedHolder holder = new TypedHolder();
    final Set.Immutable<Object> set = PersistentTrieSet.of(holder);
    holder.collection = set;
    final ClassCastException e =
        assertThrows(ClassCastException.class, () -> deserialize(serialize(set)));
    assertTrue(e.getMessage(), e.getMessage().contains(PROXY));
  }

  @Test
  public void cycleThatStartsAtAnElementReadsBackAsACycle() throws Exception {
    final Holder holder = new Holder();
    final Set.Immutable<Object> set = PersistentTrieSet.of(1, holder);
    holder.collection = set;
    final Holder copiedHolder = deserialize(serialize(holder));
    assertEquals("class of the collection field", PersistentTrieSet.class,
        copiedHolder.collection.getClass());
    final Set.Immutable<Object> copiedSet = (Set.Immutable<Object>) copiedHolder.collection;
    assertEquals("size of the copy", 2, copiedSet.size());
    assertTrue("the copy contains the element that refers to it",
        copiedSet.contains(copiedHolder));
  }

  @Test
  public void elementThatIsHashedBeforeItsFieldsAreReadFailsAsInHashSet() throws Exception {
    final NamedElement element = new NamedElement("element");
    final Set.Immutable<Object> set = PersistentTrieSet.of(element);
    element.collection = set;
    final byte[] stream = serialize(element);
    assertThrows("reading the set", NullPointerException.class, () -> deserialize(stream));

    final NamedElement hashSetElement = new NamedElement("element");
    final HashSet<Object> hashSet = new HashSet<>();
    hashSet.add(hashSetElement);
    hashSetElement.collection = hashSet;
    final byte[] hashSetStream = serialize(hashSetElement);
    assertThrows("reading the java.util.HashSet", NullPointerException.class,
        () -> deserialize(hashSetStream));
  }

  @Test
  public void transientIsNotSerializable() {
    final NotSerializableException e = assertThrows(NotSerializableException.class,
        () -> serialize(PersistentTrieSet.of(1, 2, 3).asTransient()));
    assertEquals(PersistentTrieSet.TransientTrieSet.class.getName(), e.getMessage());
  }
}
