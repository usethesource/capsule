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
import io.usethesource.capsule.SerializationElements.NamedElement;
import io.usethesource.capsule.SerializationStreams.ProxyStream;
import io.usethesource.capsule.Set;
import io.usethesource.capsule.SetMultimap;
import io.usethesource.capsule.generators.CollidableInteger;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamException;
import java.io.Serializable;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.TreeSet;
import org.junit.Test;

public class PersistentTrieSetMultimapSerializationTest {

  private static final String PROXY =
      "io.usethesource.capsule.core.PersistentTrieSetMultimap$SerializationProxy";

  private static class ForgedAbstractMultimap implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  private static final class ForgedMultimap extends ForgedAbstractMultimap {
    private static final long serialVersionUID = 1L;
  }

  private static final class Holder implements Serializable {
    private static final long serialVersionUID = 1L;
    Object collection;
  }

  private static final class TypedHolder implements Serializable {
    private static final long serialVersionUID = 1L;
    SetMultimap.Immutable<?, ?> collection;
  }

  private static final class Subclass extends PersistentTrieSetMultimap<Object, Object> {
    private static final long serialVersionUID = 1L;

    Subclass() {
      super(((PersistentTrieSetMultimap<Object, Object>) PersistentTrieSetMultimap.of())
          .getRootNode(), 0, 0, 0);
    }
  }

  private static final class Shape {
    final String name;
    final PersistentTrieSetMultimap<Object, Object> multimap;

    Shape(String name, SetMultimap.Immutable<?, ?> multimap) {
      this.name = name;
      this.multimap = (PersistentTrieSetMultimap<Object, Object>) multimap;
    }
  }

  private static List<Shape> shapes() {
    final List<Shape> shapes = new ArrayList<>();
    shapes.add(new Shape("1 key, 1 value", oneKey(1, "a")));
    shapes.add(new Shape("1 key, 3 values", oneKey(1, "a", "b", "c")));
    shapes.add(new Shape("1 key, 10 values", oneKey(1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9)));
    shapes.add(new Shape("1,000 pairs over 300 keys", pairs(1_000, 300)));
    shapes.add(new Shape("2^16 pairs over 2^14 keys", pairs(1 << 16, 1 << 14)));

    SetMultimap.Immutable<Object, Object> edited = pairs(1_000, 300);
    for (int i = 0; i < 1_000; i += 3) {
      edited = edited.__remove(i % 300, i);
    }
    shapes.add(new Shape("pairs after removals", edited));

    final SetMultimap.Transient<Object, Object> collisions = PersistentTrieSetMultimap.transientOf();
    collisions.__insert("Aa", 1);
    collisions.__insert("BB", 2);
    collisions.__insert("BB", 3);
    collisions.__insert("x", 4);
    collisions.__insert("AaAa", 5);
    collisions.__insert("BBBB", 6);
    collisions.__insert("AaBB", 7);
    final Shape collisionShape = new Shape("hash collisions", collisions.freeze());
    assertEquals("collision nodes of the collision fixture", 2,
        collisionNodes(collisionShape.multimap));
    shapes.add(collisionShape);

    final SetMultimap.Transient<Object, Object> deep = PersistentTrieSetMultimap.transientOf();
    deep.__insert(new CollidableInteger(0, 0), "a");
    deep.__insert(new CollidableInteger(1, 1 << 30), "b");
    deep.__insert(new CollidableInteger(1, 1 << 30), "c");
    deep.__insert(new CollidableInteger(2, 0), "d");
    final Shape deepShape = new Shape("deep trie", deep.freeze());
    assertEquals("nodes of the deep fixture", 8, deepShape.multimap.getNodeCount());
    assertEquals("collision nodes of the deep fixture", 1, collisionNodes(deepShape.multimap));
    shapes.add(deepShape);

    final SetMultimap.Transient<Object, Object> days = PersistentTrieSetMultimap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      days.__insert(day, day.getValue());
      days.__insert(day, -day.getValue());
    }
    shapes.add(new Shape("enum keys", days.freeze()));
    return shapes;
  }

  private static SetMultimap.Immutable<Object, Object> oneKey(Object key, Object... values) {
    final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
    for (Object value : values) {
      builder.__insert(key, value);
    }
    return builder.freeze();
  }

  private static SetMultimap.Immutable<Object, Object> pairs(int size, int keys) {
    final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
    for (int i = 0; i < size; i++) {
      builder.__insert(i % keys, i);
    }
    return builder.freeze();
  }

  private static int collisionNodes(PersistentTrieSetMultimap<?, ?> multimap) {
    int count = 0;
    for (Iterator<?> it = multimap.nodeIterator(); it.hasNext(); ) {
      if (it.next().getClass().getSimpleName().equals("HashCollisionNode")) {
        count++;
      }
    }
    return count;
  }

  @Test
  public void serializationRoundTripPreservesEmptySingletonIdentity() throws Exception {
    final SetMultimap.Immutable<Object, Object> empty = PersistentTrieSetMultimap.of();
    assertSame("the empty multimap read back", empty, deserialize(serialize(empty)));
    assertSame("the empty multimap read back from the result of removals", empty,
        deserialize(serialize(oneKey(1, 2).__remove(1, 2))));
  }

  @Test
  public void serializationRoundTripOfEveryShape() throws Exception {
    for (Shape shape : shapes()) {
      final Object read = deserialize(serialize(shape.multimap));
      assertEquals(shape.name + " class", PersistentTrieSetMultimap.class, read.getClass());
      final PersistentTrieSetMultimap<Object, Object> copy =
          (PersistentTrieSetMultimap<Object, Object>) read;
      assertEquals(shape.name, shape.multimap, copy);
      assertEquals(shape.name + " size", shape.multimap.size(), copy.size());
      assertEquals(shape.name + " key count", shape.multimap.sizeDistinct(), copy.sizeDistinct());
      assertEquals(shape.name + " hash code", shape.multimap.hashCode(), copy.hashCode());
      if (collisionNodes(shape.multimap) == 0) {
        assertEquals(shape.name + " iteration order", entries(shape.multimap), entries(copy));
      } else {
        assertEquals(shape.name + " entries", new HashSet<>(entries(shape.multimap)),
            new HashSet<>(entries(copy)));
      }
      assertEquals(shape.name + " node count", shape.multimap.getNodeCount(),
          copy.getNodeCount());
      for (Object key : shape.multimap.keySet()) {
        assertEquals(shape.name + " values of " + key, shape.multimap.get(key), copy.get(key));
        assertEquals(shape.name + " class of the values of " + key,
            shape.multimap.get(key).getClass(), copy.get(key).getClass());
      }
    }
  }

  @Test
  public void streamDoesNotHoldTheClassOfAValueSet() throws Exception {
    final Set.Immutable<Object> values = AbstractSpecialisedImmutableSet.setOf("a", "b", "c");
    final SetMultimap.Immutable<Object, Object> multimap =
        PersistentTrieSetMultimap.of().__put(1, values);
    assertEquals("class of the value set before writing", values.getClass(),
        multimap.get(1).getClass());
    final java.util.Set<String> names = new TreeSet<>();
    final SetMultimap.Immutable<Object, Object> copy =
        deserializeRecordingClasses(serialize(multimap), names);
    assertEquals("classes in the stream",
        java.util.Set.of(PROXY, Integer.class.getName(), Number.class.getName()), names);
    assertEquals(multimap, copy);
    assertEquals("class of the value set after reading",
        oneKey(1, "a", "b", "c").get(1).getClass(),
        copy.get(1).getClass());
  }

  @Test
  public void serializedFormIsTheFormatVersionTheKeyCountAndTheGroups() throws Exception {
    final SetMultimap.Transient<String, String> builder = PersistentTrieSetMultimap.transientOf();
    builder.__insert("a", "x");
    builder.__insert("a", "y");
    builder.__insert("b", "z");
    final SetMultimap.Immutable<String, String> multimap = builder.freeze();
    final ProxyStream expected = proxyStream(PROXY).ints(1, 2);
    for (String key : multimap.keySet()) {
      final Set.Immutable<String> values = multimap.get(key);
      expected.strings(key).ints(values.size()).strings(values.toArray(new String[0]));
    }
    final byte[] form = expected.end();
    assertArrayEquals(form, serialize(multimap));
    assertEquals(multimap, deserialize(form));

    final byte[] emptyForm = proxyStream(PROXY).ints(1, 0).end();
    assertArrayEquals(emptyForm, serialize(PersistentTrieSetMultimap.of()));
    assertSame(PersistentTrieSetMultimap.of(), deserialize(emptyForm));
  }

  @Test
  public void serializedFormNamesOnlyTheProxyAndTheElementClasses() throws Exception {
    final java.util.Set<String> names = new TreeSet<>();
    deserializeRecordingClasses(serialize(pairs(1_000, 300)), names);
    assertEquals("classes in the stream",
        java.util.Set.of(PROXY, Integer.class.getName(), Number.class.getName()), names);
  }

  @Test
  public void multimapClassesHaveNoSerializedFieldsAndKeepTheirSerialVersionUids() {
    for (Class<?> c : new Class<?>[]{PersistentTrieSetMultimap.class,
        AbstractPersistentTrieSetMultimap.class}) {
      final ObjectStreamClass descriptor = ObjectStreamClass.lookup(c);
      assertEquals("serialized fields of " + c.getSimpleName(), 0,
          descriptor.getFields().length);
      assertEquals("serialVersionUID of " + c.getSimpleName(), 42L,
          descriptor.getSerialVersionUID());
    }
  }

  @Test
  public void streamWithAnUnknownFormatVersionIsRejected() {
    for (int version : new int[]{Integer.MIN_VALUE, -1, 0, 2}) {
      final byte[] form = proxyStream(PROXY).ints(version, 1).strings("a").ints(1).strings("x")
          .end();
      final InvalidObjectException e = assertThrows("format version " + version,
          InvalidObjectException.class, () -> deserialize(form));
      assertEquals("Unsupported serialized multimap format version " + version, e.getMessage());
    }
  }

  @Test
  public void streamWithANegativeKeyCountIsRejected() {
    final byte[] form = proxyStream(PROXY).ints(1, -1).end();
    final InvalidObjectException e =
        assertThrows(InvalidObjectException.class, () -> deserialize(form));
    assertEquals("Negative serialized multimap key count -1", e.getMessage());
  }

  @Test
  public void streamWithAKeyWithoutValuesIsRejected() {
    for (int valueCount : new int[]{0, -1}) {
      final byte[] form = proxyStream(PROXY).ints(1, 1).strings("a").ints(valueCount).end();
      final InvalidObjectException e = assertThrows("value count " + valueCount,
          InvalidObjectException.class, () -> deserialize(form));
      assertEquals("Serialized multimap key with value count " + valueCount, e.getMessage());
    }
  }

  @Test
  public void streamWithFewerGroupsOrValuesThanItsCountsIsRejected() {
    final byte[] fewerGroups = proxyStream(PROXY).ints(1, Integer.MAX_VALUE).strings("a").ints(1)
        .strings("x").end();
    assertThrows("fewer groups", ObjectStreamException.class, () -> deserialize(fewerGroups));
    final byte[] fewerValues = proxyStream(PROXY).ints(1, 1).strings("a")
        .ints(Integer.MAX_VALUE).strings("x").end();
    assertThrows("fewer values", ObjectStreamException.class, () -> deserialize(fewerValues));
  }

  @Test
  public void streamWithANullKeyReadsBack() throws Exception {
    final byte[] form = proxyStream(PROXY).ints(1, 1).strings((String) null).ints(1).strings("x")
        .end();
    final Object nothing = null;
    assertEquals(PersistentTrieSetMultimap.of().__insert(nothing, "x"), deserialize(form));
  }

  @Test
  public void streamWithANullValueReadsBack() throws Exception {
    final Object nothing = null;
    final byte[] single = proxyStream(PROXY).ints(1, 1).strings("a").ints(1)
        .strings((String) null).end();
    assertEquals("single value", PersistentTrieSetMultimap.of().__insert("a", nothing),
        deserialize(single));
    final byte[] form = proxyStream(PROXY).ints(1, 1).strings("a").ints(2).strings("x", null)
        .end();
    assertEquals("one of two values",
        PersistentTrieSetMultimap.of().__insert("a", "x").__insert("a", nothing),
        deserialize(form));
  }

  @Test
  public void streamWithDuplicateValuesReadsBackWithTheDuplicatesCollapsed() throws Exception {
    final SetMultimap.Immutable<Object, Object> single =
        deserialize(proxyStream(PROXY).ints(1, 1).strings("a").ints(2).strings("x", "x").end());
    assertEquals(oneKey("a", "x"), single);
    assertEquals("size", 1, single.size());
    final SetMultimap.Immutable<Object, Object> several = deserialize(
        proxyStream(PROXY).ints(1, 1).strings("a").ints(4).strings("x", "y", "x", "z").end());
    assertEquals(oneKey("a", "x", "y", "z"), several);
    assertEquals("size of the multimap with several values", 3, several.size());
    assertEquals("class of the values", oneKey("a", "x", "y", "z").get("a").getClass(),
        several.get("a").getClass());
  }

  @Test
  public void streamWithARepeatedKeyReadsBackWithTheGroupsJoined() throws Exception {
    final String[][][] groups = {
        {{"a", "x"}, {"a", "y"}},
        {{"a", "x"}, {"a", "y", "z"}},
        {{"a", "x", "y"}, {"a", "z"}},
        {{"a", "x", "y"}, {"a", "y", "z"}},
        {{"Aa", "x"}, {"BB", "y"}, {"Aa", "z", "x"}}};
    for (String[][] stream : groups) {
      final ProxyStream form = proxyStream(PROXY).ints(1, stream.length);
      final SetMultimap.Transient<Object, Object> expected =
          PersistentTrieSetMultimap.transientOf();
      for (String[] group : stream) {
        form.strings(group[0]).ints(group.length - 1)
            .strings(Arrays.copyOfRange(group, 1, group.length));
        for (int i = 1; i < group.length; i++) {
          expected.__insert(group[0], group[i]);
        }
      }
      final String name = Arrays.deepToString(stream);
      final SetMultimap.Immutable<Object, Object> read = deserialize(form.end());
      assertEquals(name, expected.freeze(), read);
      assertEquals(name + " size", expected.size(), read.size());
      assertEquals(name + " key count", expected.sizeDistinct(), read.sizeDistinct());
    }
  }

  @Test
  public void multimapWhoseKeysOrValuesBecameEqualReadsBackWithThemCollapsed() throws Exception {
    final Mutable firstKey = new Mutable(1, "first");
    final Mutable secondKey = new Mutable(2, "second");
    final SetMultimap.Transient<Object, Object> keys = PersistentTrieSetMultimap.transientOf();
    keys.__insert(firstKey, "a");
    keys.__insert(secondKey, "b");
    keys.__insert(secondKey, "c");
    final SetMultimap.Immutable<Object, Object> multimap = keys.freeze();
    secondKey.id = 1;
    final byte[] stream = serialize(multimap);
    final byte[] oneGroup = proxyStream(PROXY).ints(1, 1).end();
    assertArrayEquals("the stream starts with one group for the keys that became equal",
        Arrays.copyOf(oneGroup, oneGroup.length - 1), Arrays.copyOf(stream, oneGroup.length - 1));
    final SetMultimap.Immutable<Object, Object> copy = deserialize(stream);
    assertEquals("key count of the copy", 1, copy.sizeDistinct());
    assertEquals("size of the copy", 3, copy.size());
    assertEquals("values of the copy", PersistentTrieSet.of("a", "b", "c"),
        copy.get(new Mutable(1, "probe")));
    assertEquals("the key instance that the copy keeps", "first",
        copy.keySet().iterator().next().toString());

    final Mutable firstValue = new Mutable(1, "first");
    final Mutable secondValue = new Mutable(2, "second");
    final SetMultimap.Immutable<Object, Object> values = oneKey("k", firstValue, secondValue, 3);
    secondValue.id = 1;
    final SetMultimap.Immutable<Object, Object> valuesCopy = deserialize(serialize(values));
    assertEquals("size of the copy whose values became equal", 2, valuesCopy.size());
    assertEquals(oneKey("k", new Mutable(1, "probe"), 3), valuesCopy);
  }

  @Test
  public void equalValuesOfAKeyReadBackAsTheFirstOfThem() throws Exception {
    final Mutable firstValue = new Mutable(1, "first");
    final Mutable secondValue = new Mutable(2, "second");
    final SetMultimap.Immutable<Object, Object> group = oneKey("k", firstValue, secondValue, 3);
    assertEquals("the value that the stream holds first", "first",
        group.get("k").iterator().next().toString());
    secondValue.id = 1;
    final SetMultimap.Immutable<Object, Object> groupCopy = deserialize(serialize(group));
    assertEquals("size of the copy of the group", 2, groupCopy.size());
    assertEquals("the value instance that the group keeps", "first",
        groupCopy.get("k").stream().filter(Mutable.class::isInstance).findFirst().get()
            .toString());

    final Mutable firstKey = new Mutable(1, "first key");
    final Mutable thirdKey = new Mutable(3, "third key");
    final Mutable thirdKeyValue = new Mutable(11, "second");
    final SetMultimap.Transient<Object, Object> keys = PersistentTrieSetMultimap.transientOf();
    keys.__insert(firstKey, new Mutable(10, "first"));
    keys.__insert(new Mutable(2, "second key"), "x");
    keys.__insert(thirdKey, thirdKeyValue);
    final SetMultimap.Immutable<Object, Object> joined = keys.freeze();
    thirdKey.id = 1;
    thirdKeyValue.id = 10;
    final byte[] stream = serialize(joined);
    final byte[] threeGroups = proxyStream(PROXY).ints(1, 3).end();
    assertArrayEquals("the stream holds the keys that became equal in two groups",
        Arrays.copyOf(threeGroups, threeGroups.length - 1),
        Arrays.copyOf(stream, threeGroups.length - 1));
    final SetMultimap.Immutable<Object, Object> joinedCopy = deserialize(stream);
    assertEquals("size of the copy of the joined groups", 2, joinedCopy.size());
    final Mutable probe = new Mutable(1, "probe");
    assertEquals("the key instance that the joined groups keep", "first key",
        joinedCopy.keySet().stream().filter(probe::equals).findFirst().get().toString());
    assertEquals("the value instance that the joined groups keep", "first",
        joinedCopy.get(probe).iterator().next().toString());
  }

  @Test
  public void multimapWithNullKeysAndValuesRoundTrips() throws Exception {
    final Object nothing = null;
    final SetMultimap.Immutable<Object, Object> multimap = PersistentTrieSetMultimap.of()
        .__insert(1, 2).__insert(1, nothing).__insert(nothing, "x").__insert(3, nothing);
    assertEquals("size of the multimap", 4, multimap.size());
    final SetMultimap.Immutable<Object, Object> copy = deserialize(serialize(multimap));
    assertEquals(multimap, copy);
    assertEquals("hash code", multimap.hashCode(), copy.hashCode());
    assertTrue("1 -> null", copy.containsEntry(1, nothing));
    assertTrue("null -> x", copy.containsEntry(nothing, "x"));
    assertTrue("3 -> null", copy.containsEntry(3, nothing));
  }

  @Test
  public void streamThatNamesTheMultimapClassAndItsSuperclassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedMultimap(), PersistentTrieSetMultimap.class,
        AbstractPersistentTrieSetMultimap.class);
    final java.util.Set<String> names = new TreeSet<>();
    final InvalidObjectException e = assertThrows(InvalidObjectException.class,
        () -> deserializeRecordingClasses(forged, names));
    assertTrue(e.getMessage(), e.getMessage().startsWith(
        "This release cannot read a stream that names the class "
            + PersistentTrieSetMultimap.class.getName() + "."));
    assertTrue(e.getMessage(), e.getMessage().contains("A prior release wrote this stream"));
    assertEquals("classes in the forged stream", java.util.Set.of(
        PersistentTrieSetMultimap.class.getName(),
        AbstractPersistentTrieSetMultimap.class.getName()), names);
  }

  @Test
  public void streamThatNamesTheMultimapClassWithoutItsSuperclassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedAbstractMultimap(),
        PersistentTrieSetMultimap.class);
    final java.util.Set<String> names = new TreeSet<>();
    final InvalidObjectException e = assertThrows(InvalidObjectException.class,
        () -> deserializeRecordingClasses(forged, names));
    assertTrue(e.getMessage(), e.getMessage().startsWith(
        "This release cannot read a stream that names the class "
            + PersistentTrieSetMultimap.class.getName() + "."));
    assertEquals("classes in the forged stream",
        java.util.Set.of(PersistentTrieSetMultimap.class.getName()), names);
  }

  @Test
  public void streamThatNamesANodeClassIsRejected() throws Exception {
    final String[][] nodes = {
        {"io.usethesource.capsule.core.PersistentTrieSetMultimap$BitmapIndexedSetMultimapNode",
            "-9098955886704111869"},
        {"io.usethesource.capsule.core.PersistentTrieSetMultimap$HashCollisionNode",
            "-8317445143279296439"}};
    for (String[] node : nodes) {
      final byte[] stream = streamOfAnObjectWithoutFields(node[0], Long.parseLong(node[1]));
      final InvalidClassException e =
          assertThrows(node[0], InvalidClassException.class, () -> deserialize(stream));
      assertEquals(node[0] + "; class invalid for deserialization", e.getMessage());
    }
  }

  @Test
  public void backReferenceFromAValueReadsAsTheProxy() throws Exception {
    final Holder holder = new Holder();
    final SetMultimap.Immutable<Object, Object> multimap =
        PersistentTrieSetMultimap.of(1, "one", 2, holder);
    holder.collection = multimap;
    final Object copy = deserialize(serialize(multimap));
    assertEquals("class of the copy", PersistentTrieSetMultimap.class, copy.getClass());
    final SetMultimap.Immutable<Object, Object> copiedMultimap =
        (SetMultimap.Immutable<Object, Object>) copy;
    assertEquals(Set.Immutable.of("one"), copiedMultimap.get(1));
    final Object backReference =
        ((Holder) copiedMultimap.get(2).iterator().next()).collection;
    assertNotSame("the back-reference", copy, backReference);
    assertEquals("class of the back-reference", PROXY, backReference.getClass().getName());
  }

  @Test
  public void backReferenceThroughAMultimapTypedFieldIsRejected() {
    final TypedHolder holder = new TypedHolder();
    final SetMultimap.Immutable<Object, Object> multimap = oneKey(1, holder);
    holder.collection = multimap;
    final ClassCastException e =
        assertThrows(ClassCastException.class, () -> deserialize(serialize(multimap)));
    assertTrue(e.getMessage(), e.getMessage().contains(PROXY));
  }

  @Test
  public void cycleThroughAValueThatStartsAtTheValueReadsBackAsACycle() throws Exception {
    final Holder holder = new Holder();
    final SetMultimap.Immutable<Object, Object> multimap =
        PersistentTrieSetMultimap.of(1, "one", 2, holder);
    holder.collection = multimap;
    final Holder copiedHolder = deserialize(serialize(holder));
    assertEquals("class of the collection field", PersistentTrieSetMultimap.class,
        copiedHolder.collection.getClass());
    final SetMultimap.Immutable<Object, Object> copiedMultimap =
        (SetMultimap.Immutable<Object, Object>) copiedHolder.collection;
    assertEquals(Set.Immutable.of("one"), copiedMultimap.get(1));
    assertSame("the value that refers to the multimap", copiedHolder,
        copiedMultimap.get(2).iterator().next());
  }

  @Test
  public void keyOrValueThatIsHashedBeforeItsFieldsAreReadFailsAsInHashMap() throws Exception {
    final NamedElement key = new NamedElement("key");
    final SetMultimap.Immutable<Object, Object> keyed = oneKey(key, 1);
    key.collection = keyed;
    final byte[] keyStream = serialize(key);
    assertThrows("reading the multimap with the element as a key", NullPointerException.class,
        () -> deserialize(keyStream));

    final NamedElement value = new NamedElement("value");
    final SetMultimap.Immutable<Object, Object> valued = oneKey(1, "other", value);
    value.collection = valued;
    final byte[] valueStream = serialize(value);
    assertThrows("reading the multimap with the element as one of two values",
        NullPointerException.class, () -> deserialize(valueStream));
  }

  @Test
  public void singleValueOfACollidingKeyThatIsHashedBeforeItsFieldsAreReadFails()
      throws Exception {
    assertEquals("hash codes of the keys", "Aa".hashCode(), "BB".hashCode());
    final NamedElement value = new NamedElement("value");
    final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
    builder.__insert("Aa", value);
    builder.__insert("BB", 1);
    final SetMultimap.Immutable<Object, Object> multimap = builder.freeze();
    assertEquals("collision nodes of the multimap", 1,
        collisionNodes((PersistentTrieSetMultimap<?, ?>) multimap));
    value.collection = multimap;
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
  public void singleValueThatIsReadBeforeItsFieldsReadsBackAsACycle() throws Exception {
    final NamedElement value = new NamedElement("value");
    final SetMultimap.Immutable<Object, Object> multimap = oneKey(1, value);
    value.collection = multimap;
    final NamedElement copy = deserialize(serialize(value));
    assertEquals("value", copy.name);
    final SetMultimap.Immutable<Object, Object> copiedMultimap =
        (SetMultimap.Immutable<Object, Object>) copy.collection;
    assertEquals("size of the copied multimap", 1, copiedMultimap.size());
    assertSame("the single value of the key", copy, copiedMultimap.get(1).iterator().next());
  }

  @Test
  public void subclassIsNotSerializable() {
    final NotSerializableException e =
        assertThrows(NotSerializableException.class, () -> serialize(new Subclass()));
    assertEquals(Subclass.class.getName(), e.getMessage());
  }

  @Test
  public void transientIsNotSerializable() {
    final SetMultimap.Transient<Object, Object> active = oneKey(1, "a", "b").asTransient();
    final SetMultimap.Transient<Object, Object> frozen = oneKey(1, "a", "b").asTransient();
    frozen.freeze();
    for (SetMultimap.Transient<Object, Object> builder : List.of(active, frozen)) {
      final NotSerializableException e =
          assertThrows(NotSerializableException.class, () -> serialize(builder));
      assertEquals(PersistentTrieSetMultimap.TransientTrieSetMultimap.class.getName(),
          e.getMessage());
    }
  }

  private static List<java.util.Map.Entry<Object, Object>> entries(
      SetMultimap<Object, Object> multimap) {
    final List<java.util.Map.Entry<Object, Object>> entries = new ArrayList<>();
    multimap.entryIterator().forEachRemaining(entries::add);
    return entries;
  }
}
