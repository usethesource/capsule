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
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.BinaryRelation;
import io.usethesource.capsule.SerializationElements.NamedElement;
import io.usethesource.capsule.SerializationStreams.ProxyStream;
import io.usethesource.capsule.Set;
import io.usethesource.capsule.SetMultimap;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamException;
import java.io.Serializable;
import java.time.DayOfWeek;
import java.time.Month;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.Test;

public class PersistentBidirectionalTrieSetMultimapSerializationTest {

  private static final String PROXY =
      "io.usethesource.capsule.core.PersistentBidirectionalTrieSetMultimap$SerializationProxy";

  private static final class ForgedRelation implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  private static final class Holder implements Serializable {
    private static final long serialVersionUID = 1L;
    Object collection;
  }

  private static final class Subclass extends PersistentBidirectionalTrieSetMultimap<Object, Object> {
    private static final long serialVersionUID = 1L;

    Subclass() {
      super(PersistentTrieSetMultimap.<Object, Object>of().__insert(1, "a"),
          PersistentTrieSetMultimap.<Object, Object>of().__insert("a", 1));
    }
  }

  private static final class Shape {
    final String name;
    final BinaryRelation.Immutable<Object, Object> relation;

    Shape(String name, BinaryRelation.Immutable<Object, Object> relation) {
      this.name = name;
      this.relation = relation;
    }
  }

  private static List<Shape> shapes() {
    final List<Shape> shapes = new ArrayList<>();
    shapes.add(new Shape("1 pair", relation(1, "a")));
    shapes.add(new Shape("3 pairs", relation(1, "a", 1, "b", 2, "a")));

    final BinaryRelation.Transient<Object, Object> pairs =
        PersistentBidirectionalTrieSetMultimap.transientOf();
    for (int i = 0; i < 1_000; i++) {
      pairs.__insert(i % 300, i % 7);
    }
    shapes.add(new Shape("1,000 pairs", pairs.freeze()));

    shapes.add(new Shape("hash collisions in both directions",
        relation("Aa", "AaAa", "BB", "BBBB", "Aa", "AaBB", "x", "BBAa")));

    final BinaryRelation.Transient<Object, Object> days =
        PersistentBidirectionalTrieSetMultimap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      days.__insert(day, Month.of(day.getValue()));
      days.__insert(day, Month.of(day.getValue() + 1));
    }
    shapes.add(new Shape("enum keys and values", days.freeze()));
    return shapes;
  }

  private static BinaryRelation.Immutable<Object, Object> relation(Object... pairs) {
    final BinaryRelation.Transient<Object, Object> builder =
        PersistentBidirectionalTrieSetMultimap.transientOf();
    for (int i = 0; i < pairs.length; i += 2) {
      builder.__insert(pairs[i], pairs[i + 1]);
    }
    return builder.freeze();
  }

  @Test
  public void serializationRoundTripOfTheEmptyRelationUsesTheEmptyMultimaps() throws Exception {
    final BinaryRelation.Immutable<Object, Object> copy =
        deserialize(serialize(PersistentBidirectionalTrieSetMultimap.of()));
    assertTrue("the copy is empty", copy.isEmpty());
    assertSame("forward direction of the copy", PersistentTrieSetMultimap.of(),
        copy.toSetMultimap());
    assertSame("inverse direction of the copy", PersistentTrieSetMultimap.of(),
        copy.inverse().toSetMultimap());
  }

  @Test
  public void serializationRoundTripOfEveryShape() throws Exception {
    for (Shape shape : shapes()) {
      final Object read = deserialize(serialize(shape.relation));
      assertEquals(shape.name + " class", PersistentBidirectionalTrieSetMultimap.class,
          read.getClass());
      final BinaryRelation.Immutable<Object, Object> copy =
          (BinaryRelation.Immutable<Object, Object>) read;
      assertEquals(shape.name, shape.relation, copy);
      assertEquals(shape.name + " size", shape.relation.size(), copy.size());
      assertEquals(shape.name + " key count", shape.relation.sizeDistinct(), copy.sizeDistinct());
      assertEquals(shape.name + " hash code", shape.relation.hashCode(), copy.hashCode());
      assertEquals(shape.name + " iteration order", entries(shape.relation), entries(copy));
      assertEquals(shape.name + " inverse", shape.relation.inverse(), copy.inverse());
      assertEquals(shape.name + " inverse size", shape.relation.inverse().size(),
          copy.inverse().size());
      for (Object value : shape.relation.values()) {
        assertTrue(shape.name + " contains the value " + value, copy.containsValue(value));
      }
    }
  }

  @Test
  public void relationWithAMismatchedInverseReadsBackWithAMatchingInverse() throws Exception {
    final SetMultimap.Immutable<Object, Object> forward =
        PersistentTrieSetMultimap.of(1, "a", 2, "b");
    final SetMultimap.Immutable<Object, Object> unrelated = PersistentTrieSetMultimap.of("z", 9);
    final BinaryRelation.Immutable<Object, Object> relation =
        new PersistentBidirectionalTrieSetMultimap<>(forward, unrelated);
    final BinaryRelation.Immutable<Object, Object> copy = deserialize(serialize(relation));
    assertEquals("forward direction of the copy", forward, copy.toSetMultimap());
    assertEquals("inverse direction of the copy", forward.inverseMap(),
        copy.inverse().toSetMultimap());
  }

  @Test
  public void equalKeysOfTheInverseReadBackAsTheInstancesOfTheForwardDirection()
      throws Exception {
    final String first = new String("key");
    final String second = new String("key");
    final BinaryRelation.Immutable<Object, Object> relation = relation(first, "a", second, "b");
    assertSame("key of the forward direction", first,
        relation.keySet().iterator().next());
    assertSame("key of the inverse for a", first,
        relation.inverse().get("a").iterator().next());
    assertSame("key of the inverse for b", second,
        relation.inverse().get("b").iterator().next());

    final BinaryRelation.Immutable<Object, Object> copy = deserialize(serialize(relation));
    final Object forwardKey = copy.keySet().iterator().next();
    assertSame("key of the copy's inverse for a", forwardKey,
        copy.inverse().get("a").iterator().next());
    assertSame("key of the copy's inverse for b", forwardKey,
        copy.inverse().get("b").iterator().next());
  }

  @Test
  public void serializedFormIsTheFormatVersionAndTheGroupsOfTheForwardDirection()
      throws Exception {
    final BinaryRelation.Immutable<Object, Object> relation = relation("a", "x", "a", "y", "b", "z");
    final ProxyStream expected = proxyStream(PROXY).ints(1, 2);
    for (Object key : relation.keySet()) {
      final Set.Immutable<Object> values = relation.get(key);
      expected.strings((String) key).ints(values.size())
          .strings(values.toArray(new String[0]));
    }
    final byte[] form = expected.end();
    assertArrayEquals(form, serialize(relation));
    assertEquals(relation, deserialize(form));
    assertEquals(relation.inverse(), ((BinaryRelation.Immutable<?, ?>) deserialize(form)).inverse());

    final byte[] emptyForm = proxyStream(PROXY).ints(1, 0).end();
    assertArrayEquals(emptyForm, serialize(PersistentBidirectionalTrieSetMultimap.of()));
  }

  @Test
  public void serializedFormNamesOnlyTheProxyAndTheElementClasses() throws Exception {
    final java.util.Set<String> names = new TreeSet<>();
    deserializeRecordingClasses(serialize(relation(1, "a", 2, "b")), names);
    assertEquals("classes in the stream",
        java.util.Set.of(PROXY, Integer.class.getName(), Number.class.getName()), names);
  }

  @Test
  public void relationClassHasNoSerializedFieldsAndKeepsItsSerialVersionUid() {
    final ObjectStreamClass descriptor =
        ObjectStreamClass.lookup(PersistentBidirectionalTrieSetMultimap.class);
    assertEquals("serialized fields of the relation class", 0, descriptor.getFields().length);
    assertEquals("serialVersionUID of the relation class", 42L,
        descriptor.getSerialVersionUID());
  }

  @Test
  public void streamWithAnUnknownFormatVersionIsRejected() {
    for (int version : new int[]{Integer.MIN_VALUE, -1, 0, 2}) {
      final byte[] form = proxyStream(PROXY).ints(version, 1).strings("a").ints(1).strings("x")
          .end();
      final InvalidObjectException e = assertThrows("format version " + version,
          InvalidObjectException.class, () -> deserialize(form));
      assertEquals("Unsupported serialized relation format version " + version, e.getMessage());
    }
  }

  @Test
  public void streamWithInvalidCountsIsRejected() {
    final byte[] negative = proxyStream(PROXY).ints(1, -1).end();
    assertEquals("Negative serialized relation key count -1",
        assertThrows(InvalidObjectException.class, () -> deserialize(negative)).getMessage());
    final byte[] noValues = proxyStream(PROXY).ints(1, 1).strings("a").ints(0).end();
    assertEquals("Serialized relation key with value count 0",
        assertThrows(InvalidObjectException.class, () -> deserialize(noValues)).getMessage());
    final byte[] fewer = proxyStream(PROXY).ints(1, 2).strings("a").ints(1).strings("x").end();
    assertThrows("fewer groups", ObjectStreamException.class, () -> deserialize(fewer));
  }

  @Test
  public void streamWithNullsReadsBack() throws Exception {
    final Object nothing = null;
    final byte[] nullKey = proxyStream(PROXY).ints(1, 1).strings((String) null).ints(1)
        .strings("x").end();
    final BinaryRelation.Immutable<Object, Object> withNullKey = deserialize(nullKey);
    assertEquals(BinaryRelation.Immutable.of(nothing, "x"), withNullKey);
    assertTrue("x -> null in the inverse", withNullKey.inverse().containsEntry("x", nothing));
    final byte[] nullValue = proxyStream(PROXY).ints(1, 1).strings("a").ints(1)
        .strings((String) null).end();
    final BinaryRelation.Immutable<Object, Object> withNullValue = deserialize(nullValue);
    assertEquals(BinaryRelation.Immutable.of("a", nothing), withNullValue);
    assertTrue("null -> a in the inverse", withNullValue.inverse().containsEntry(nothing, "a"));
  }

  @Test
  public void streamWithDuplicatesReadsBackWithThemCollapsed() throws Exception {
    final BinaryRelation.Immutable<Object, Object> duplicateValue = deserialize(
        proxyStream(PROXY).ints(1, 1).strings("a").ints(3).strings("x", "y", "x").end());
    assertEquals(relation("a", "x", "a", "y"), duplicateValue);
    assertEquals("inverse with a duplicate value", relation("x", "a", "y", "a"),
        duplicateValue.inverse());
    assertEquals("size with a duplicate value", 2, duplicateValue.size());

    final BinaryRelation.Immutable<Object, Object> repeatedKey = deserialize(proxyStream(PROXY)
        .ints(1, 2).strings("a").ints(1).strings("x").strings("a").ints(2).strings("x", "y")
        .end());
    assertEquals(relation("a", "x", "a", "y"), repeatedKey);
    assertEquals("inverse with a repeated key", relation("x", "a", "y", "a"),
        repeatedKey.inverse());
    assertEquals("size with a repeated key", 2, repeatedKey.size());
  }

  @Test
  public void relationWithNullKeysAndValuesRoundTrips() throws Exception {
    final Object nothing = null;
    final BinaryRelation.Immutable<Object, Object> relation =
        BinaryRelation.Immutable.of(1, 2, 1, nothing, nothing, 3);
    final BinaryRelation.Immutable<Object, Object> copy = deserialize(serialize(relation));
    assertEquals(relation, copy);
    assertEquals("inverse", relation.inverse(), copy.inverse());
    assertTrue("null -> 1 in the inverse", copy.inverse().containsEntry(nothing, 1));
    assertTrue("3 -> null in the inverse", copy.inverse().containsEntry(3, nothing));
  }

  @Test
  public void streamThatNamesTheRelationClassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedRelation(),
        PersistentBidirectionalTrieSetMultimap.class);
    final java.util.Set<String> names = new TreeSet<>();
    final InvalidObjectException e = assertThrows(InvalidObjectException.class,
        () -> deserializeRecordingClasses(forged, names));
    assertTrue(e.getMessage(), e.getMessage().startsWith(
        "This release cannot read a stream that names the class "
            + PersistentBidirectionalTrieSetMultimap.class.getName() + "."));
    assertTrue(e.getMessage(), e.getMessage().contains("A prior release wrote this stream"));
    assertEquals("classes in the forged stream",
        java.util.Set.of(PersistentBidirectionalTrieSetMultimap.class.getName()), names);
  }

  @Test
  public void backReferenceFromAValueReadsAsTheProxy() throws Exception {
    final Holder holder = new Holder();
    final BinaryRelation.Immutable<Object, Object> relation = relation(1, "one", 2, holder);
    holder.collection = relation;
    final Object copy = deserialize(serialize(relation));
    assertEquals("class of the copy", PersistentBidirectionalTrieSetMultimap.class,
        copy.getClass());
    final BinaryRelation.Immutable<Object, Object> copiedRelation =
        (BinaryRelation.Immutable<Object, Object>) copy;
    final Holder copiedHolder = (Holder) copiedRelation.get(2).iterator().next();
    assertNotSame("the back-reference", copy, copiedHolder.collection);
    assertEquals("class of the back-reference", PROXY,
        copiedHolder.collection.getClass().getName());
    assertEquals("key of the value in the copy's inverse", Set.Immutable.of(2),
        copiedRelation.inverse().get(copiedHolder));
  }

  @Test
  public void cycleThroughAValueThatStartsAtTheValueReadsBackAsACycle() throws Exception {
    final Holder holder = new Holder();
    final BinaryRelation.Immutable<Object, Object> relation = relation(1, "one", 2, holder);
    holder.collection = relation;
    final Holder copiedHolder = deserialize(serialize(holder));
    assertEquals("class of the collection field", PersistentBidirectionalTrieSetMultimap.class,
        copiedHolder.collection.getClass());
    final BinaryRelation.Immutable<Object, Object> copiedRelation =
        (BinaryRelation.Immutable<Object, Object>) copiedHolder.collection;
    assertSame("the value that refers to the relation", copiedHolder,
        copiedRelation.get(2).iterator().next());
    assertEquals("key of the value in the copy's inverse", Set.Immutable.of(2),
        copiedRelation.inverse().get(copiedHolder));
  }

  @Test
  public void keyOrValueThatIsHashedBeforeItsFieldsAreReadFailsAsInHashMap() throws Exception {
    final NamedElement key = new NamedElement("key");
    final BinaryRelation.Immutable<Object, Object> keyed = relation(key, 1);
    key.collection = keyed;
    final byte[] keyStream = serialize(key);
    assertThrows("reading the relation with the element as a key", NullPointerException.class,
        () -> deserialize(keyStream));

    final NamedElement value = new NamedElement("value");
    final BinaryRelation.Immutable<Object, Object> valued = relation(1, value);
    value.collection = valued;
    final byte[] valueStream = serialize(value);
    assertThrows("reading the relation with the element as a value", NullPointerException.class,
        () -> deserialize(valueStream));
  }

  @Test
  public void singleValueOfACollidingKeyThatIsHashedBeforeItsFieldsAreReadFails()
      throws Exception {
    assertEquals("hash codes of the keys", "Aa".hashCode(), "BB".hashCode());
    final NamedElement value = new NamedElement("value");
    final BinaryRelation.Immutable<Object, Object> relation = relation("Aa", value, "BB", 1);
    value.collection = relation;
    final byte[] stream = serialize(value);
    final RuntimeException e = assertThrows(RuntimeException.class, () -> deserialize(stream));
    Throwable rootCause = e;
    while (rootCause.getCause() != null) {
      rootCause = rootCause.getCause();
    }
    assertNotSame("the exception wraps its root cause", e, rootCause);
    assertEquals("root cause of " + e, NullPointerException.class, rootCause.getClass());
  }

  @Test
  public void streamThatNamesASubclassWithoutTheRelationClassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedRelation(), Subclass.class);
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
  public void transientIsNotSerializable() {
    final NotSerializableException e = assertThrows(NotSerializableException.class,
        () -> serialize(relation(1, "a").asTransient()));
    assertEquals(TransientBidirectionalTrieSetMultimap.class.getName(), e.getMessage());
  }

  private static List<java.util.Map.Entry<Object, Object>> entries(
      SetMultimap<Object, Object> multimap) {
    final List<java.util.Map.Entry<Object, Object>> entries = new ArrayList<>();
    multimap.entryIterator().forEachRemaining(entries::add);
    return entries;
  }
}
