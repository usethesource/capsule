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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.SerializationElements.Mutable;
import io.usethesource.capsule.SerializationElements.NamedElement;
import io.usethesource.capsule.SerializationElements.TransientId;
import io.usethesource.capsule.SerializationStreams.ProxyStream;
import io.usethesource.capsule.StableHashCode;
import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.trie.MapNodeResult;
import io.usethesource.capsule.generators.CollidableInteger;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamException;
import java.io.Serializable;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeSet;
import java.util.function.IntFunction;
import org.junit.Test;

public class PersistentTrieMapSerializationTest {

  private static final String PROXY =
      "io.usethesource.capsule.core.PersistentTrieMap$SerializationProxy";

  private static final class ForgedMap implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  private static final class Subclass extends PersistentTrieMap<Object, Object> {
    private static final long serialVersionUID = 1L;

    Subclass() {
      super(((PersistentTrieMap<Object, Object>) PersistentTrieMap.of()).getRootNode(), 0, 0, 0);
    }
  }

  private static final class Holder implements Serializable {
    private static final long serialVersionUID = 1L;
    Object collection;
  }

  private static final class TypedHolder implements Serializable {
    private static final long serialVersionUID = 1L;
    Map.Immutable<?, ?> collection;
  }

  private static final class NamedKey implements Serializable {
    private static final long serialVersionUID = 1L;
    Object collection;
    String name;

    NamedKey(String name) {
      this.name = name;
    }

    @Override
    public int hashCode() {
      return name.hashCode();
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof NamedKey && name.equals(((NamedKey) other).name);
    }
  }

  private static final class StableNamedValue implements Serializable, StableHashCode {
    private static final long serialVersionUID = 1L;
    Object collection;
    String name;

    StableNamedValue(String name) {
      this.name = name;
    }

    @Override
    public int hashCode() {
      return name.hashCode();
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof StableNamedValue && name.equals(((StableNamedValue) other).name);
    }
  }

  private static final class Shape {
    final String name;
    final PersistentTrieMap<Object, Object> map;

    Shape(String name, Map.Immutable<?, ?> map) {
      this.name = name;
      this.map = (PersistentTrieMap<Object, Object>) map;
    }
  }

  private static List<Shape> shapes() {
    final List<Shape> shapes = new ArrayList<>();
    shapes.add(new Shape("1 entry", PersistentTrieMap.of(1, "one")));
    for (int n : new int[]{2, 31, 32, 33, 1_000, 1 << 16}) {
      shapes.add(new Shape(n + " entries", integers(n)));
    }

    Map.Immutable<Object, Object> edited = integers(1_000);
    for (int i = 0; i < 1_000; i += 2) {
      edited = edited.__remove(i);
    }
    for (int i = 1; i < 1_000; i += 4) {
      edited = edited.__put(i, "replaced " + i);
    }
    shapes.add(new Shape("500 entries after removals and replacements", edited));

    final Map.Transient<Object, Object> collisions = PersistentTrieMap.transientOf();
    int value = 0;
    for (String key : new String[]{"Aa", "BB", "AaAa", "AaBB", "BBAa", "BBBB", "x", "y", "z"}) {
      collisions.__put(key, value++);
    }
    final Shape collisionShape = new Shape("hash collisions", collisions.freeze());
    assertEquals("collision nodes of the collision fixture", 2,
        collisionNodes(collisionShape.map));
    shapes.add(collisionShape);

    final Shape deep = new Shape("deep trie", PersistentTrieMap.of(new CollidableInteger(0, 0), "a",
        new CollidableInteger(1, 1 << 30), "b", new CollidableInteger(2, 0), "c"));
    assertEquals("nodes of the deep fixture", 8, deep.map.getNodeCount());
    assertEquals("collision nodes of the deep fixture", 1, collisionNodes(deep.map));
    shapes.add(deep);

    final Map.Transient<Object, Object> days = PersistentTrieMap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      days.__put(day, day.getValue());
    }
    shapes.add(new Shape("enum keys", days.freeze()));

    final Map.Immutable<Object, Object> inner = integers(100);
    shapes.add(new Shape("nested maps",
        PersistentTrieMap.of(1, inner, 2, PersistentTrieMap.of(), 3, inner)));

    Map.Immutable<Object, Object> overlapping = PersistentTrieMap.of();
    for (int i = 500; i < 1_500; i++) {
      overlapping = overlapping.__put(i, "incoming " + i);
    }
    shapes.add(new Shape("__putAll of two maps", integers(1_000).__putAll(overlapping)));
    shapes.add(new Shape("__putAll of maps in disjoint root slots",
        PersistentTrieMap.of(0, "a", 2, "b").__putAll(PersistentTrieMap.of(1, "c", 3, "d"))));
    Map.Immutable<Object, Object> laterVersion = edited;
    for (int i = 3; i < 1_000; i += 8) {
      laterVersion = laterVersion.__put(i, "later " + i);
    }
    shapes.add(new Shape("__mergeAll of two versions of a map",
        edited.__mergeAll(laterVersion, (existing, incoming) -> existing + "/" + incoming)));
    shapes.add(new Shape("__putAll with hash collisions", collisionShape.map.__putAll(
        PersistentTrieMap.of("BBBB", "incoming", "AaAa", "incoming", "BB", "incoming"))));
    return shapes;
  }

  private static Map.Immutable<Object, Object> integers(int size) {
    final Map.Transient<Object, Object> builder = PersistentTrieMap.transientOf();
    for (int i = 0; i < size; i++) {
      builder.__put(i, -i);
    }
    return builder.freeze();
  }

  private static Map.Immutable<Object, Object> mapOf(int size, IntFunction<?> key,
      IntFunction<?> value) {
    Map.Immutable<Object, Object> map = PersistentTrieMap.of();
    for (int i = 0; i < size; i++) {
      map = map.__put(key.apply(i), value.apply(i));
    }
    return map;
  }

  private static boolean caches(java.util.Map<?, ?> map) {
    return ((PersistentTrieMap<?, ?>) map).hasCachedHashCode();
  }

  private static int collisionNodes(PersistentTrieMap<?, ?> map) {
    int count = 0;
    for (Iterator<? extends PersistentTrieMap.AbstractMapNode<?, ?>> it = map.nodeIterator();
        it.hasNext(); ) {
      if (it.next().getClass().getSimpleName().equals("HashCollisionMapNode")) {
        count++;
      }
    }
    return count;
  }

  @Test
  public void serializationRoundTripPreservesEmptySingletonIdentity() throws Exception {
    final Map.Immutable<Object, Object> empty = PersistentTrieMap.of();
    assertSame("the empty map read back", empty, deserialize(serialize(empty)));
    assertSame("the empty map read back from the result of removals", empty,
        deserialize(serialize(PersistentTrieMap.of(1, 2).__remove(1))));
  }

  @Test
  public void serializationRoundTripOfEveryShape() throws Exception {
    for (Shape shape : shapes()) {
      final Object read;
      try {
        read = deserialize(serialize(shape.map));
      } catch (java.io.IOException e) {
        throw new AssertionError(shape.name + " reads back", e);
      }
      assertEquals(shape.name + " class", PersistentTrieMap.class, read.getClass());
      final PersistentTrieMap<Object, Object> copy = (PersistentTrieMap<Object, Object>) read;
      assertEquals(shape.name, shape.map, copy);
      assertEquals(shape.name + " size", shape.map.size(), copy.size());
      assertEquals(shape.name + " hash code", shape.map.hashCode(), copy.hashCode());
      assertEquals(shape.name + " iteration order", new ArrayList<>(shape.map.entrySet()),
          new ArrayList<>(copy.entrySet()));
      assertEquals(shape.name + " node count", shape.map.getNodeCount(), copy.getNodeCount());
      assertArrayEquals(shape.name + " arities of the nodes",
          shape.map.arityCombinationsHistogram(), copy.arityCombinationsHistogram());
      for (java.util.Map.Entry<Object, Object> entry : shape.map.entrySet()) {
        assertEquals(shape.name + " value of " + entry.getKey(), entry.getValue(),
            copy.get(entry.getKey()));
      }
    }
  }

  @Test
  public void serializationRoundTripReadsTwoReferencesToOneNestedMapAsOneMap() throws Exception {
    final Map.Immutable<Object, Object> inner = integers(100);
    final Map.Immutable<Object, Object> outer = PersistentTrieMap.of(1, inner, 2, inner);
    final Map.Immutable<Object, Object> copy = deserialize(serialize(outer));
    assertEquals(outer, copy);
    assertSame("two references to one nested map", copy.get(1), copy.get(2));
  }

  @Test
  public void roundTripsKeepTheEntriesTheHashCodeAndTheCaching() throws Exception {
    final List<Object> mutated = new ArrayList<>(List.of(1));
    final java.util.Map<String, Map.Immutable<Object, Object>> maps = new LinkedHashMap<>();
    maps.put("the empty map", PersistentTrieMap.of());
    maps.put("Integer values", mapOf(2_000, i -> i, i -> i));
    maps.put("colliding keys", mapOf(200, i -> new CollidableInteger(i, i % 16), i -> "v" + i));
    maps.put("colliding keys and ArrayList values", mapOf(200,
        i -> new CollidableInteger(i, i % 16),
        i -> i % 10 == 0 ? new ArrayList<>(List.of(i)) : i));
    maps.put("vector values", mapOf(500, i -> i, i -> i % 7 == 0
        ? Vector.Immutable.of(new ArrayList<>(List.of(i)))
        : Vector.Immutable.of(i).pushBack(-i)));
    maps.put("map values", mapOf(500, i -> i, i -> i % 7 == 0
        ? PersistentTrieMap.of(i, new ArrayList<>(List.of(i))) : PersistentTrieMap.of(i, -i)));
    maps.put("a value mutated before the write",
        PersistentTrieMap.of().__put("x", mutated).__put("y", 2));
    mutated.add(2);
    for (java.util.Map.Entry<String, Map.Immutable<Object, Object>> entry : maps.entrySet()) {
      final String name = entry.getKey();
      final Map.Immutable<Object, Object> original = entry.getValue();
      final Map.Immutable<Object, Object> copy = deserialize(serialize(original));
      assertEquals(name, original, copy);
      assertEquals(name, copy, original);
      assertEquals(name, new java.util.HashMap<>(original).hashCode(), copy.hashCode());
      assertEquals(name + " caches", caches(original), caches(copy));
      Map.Immutable<Object, Object> shrunk = copy;
      for (Object key : new ArrayList<>(original.keySet())) {
        shrunk = shrunk.__remove(key);
      }
      assertEquals(name, 0, shrunk.size());
      assertTrue(name + " caches once empty", caches(shrunk));
      assertEquals(name, 0, shrunk.hashCode());
    }
  }

  @Test
  public void serializedFormIsTheFormatVersionTheSizeAndTheEntries() throws Exception {
    final Map.Immutable<String, String> map = PersistentTrieMap.of("a", "x", "b", "y", "c", "z");
    final ProxyStream expected = proxyStream(PROXY).ints(1, 3);
    for (java.util.Map.Entry<String, String> entry : map.entrySet()) {
      expected.strings(entry.getKey(), entry.getValue());
    }
    final byte[] form = expected.end();
    assertArrayEquals(form, serialize(map));
    assertEquals(map, deserialize(form));

    final byte[] emptyForm = proxyStream(PROXY).ints(1, 0).end();
    assertArrayEquals(emptyForm, serialize(PersistentTrieMap.of()));
    assertSame(PersistentTrieMap.of(), deserialize(emptyForm));
  }

  @Test
  public void serializedFormNamesOnlyTheProxyAndTheEntryClasses() throws Exception {
    final java.util.Set<String> names = new TreeSet<>();
    deserializeRecordingClasses(serialize(integers(1_000)), names);
    assertEquals("classes in the stream",
        java.util.Set.of(PROXY, Integer.class.getName(), Number.class.getName()), names);
  }

  @Test
  public void mapClassHasNoSerializedFieldsAndKeepsItsSerialVersionUid() {
    final ObjectStreamClass descriptor = ObjectStreamClass.lookup(PersistentTrieMap.class);
    assertEquals("serialized fields of the map class", 0, descriptor.getFields().length);
    assertEquals("serialVersionUID of the map class", 42L, descriptor.getSerialVersionUID());
  }

  @Test
  public void streamWithAnUnknownFormatVersionIsRejected() {
    for (int version : new int[]{Integer.MIN_VALUE, -1, 0, 2}) {
      final byte[] form = proxyStream(PROXY).ints(version, 1).strings("a", "x").end();
      final InvalidObjectException e = assertThrows("format version " + version,
          InvalidObjectException.class, () -> deserialize(form));
      assertEquals("Unsupported serialized map format version " + version, e.getMessage());
    }
  }

  @Test
  public void streamWithANegativeSizeIsRejected() {
    final byte[] form = proxyStream(PROXY).ints(1, -1).end();
    final InvalidObjectException e =
        assertThrows(InvalidObjectException.class, () -> deserialize(form));
    assertEquals("Negative serialized map size -1", e.getMessage());
  }

  @Test
  public void streamWithFewerEntriesThanItsSizeIsRejected() {
    final byte[] form =
        proxyStream(PROXY).ints(1, Integer.MAX_VALUE).strings("a", "x", "b", "y").end();
    assertThrows(ObjectStreamException.class, () -> deserialize(form));
  }

  @Test
  public void streamWithANullKeyIsRejected() {
    final byte[] form = proxyStream(PROXY).ints(1, 2).strings("a", "x", null, "y").end();
    final InvalidObjectException e =
        assertThrows(InvalidObjectException.class, () -> deserialize(form));
    assertEquals("Null key in serialized map", e.getMessage());
  }

  @Test
  public void streamWithANullValueIsRejected() {
    final byte[] form = proxyStream(PROXY).ints(1, 2).strings("a", "x", "b", null).end();
    final InvalidObjectException e =
        assertThrows(InvalidObjectException.class, () -> deserialize(form));
    assertEquals("Null value in serialized map", e.getMessage());
  }

  @Test
  public void streamWithDuplicateKeysReadsBackWithTheLastValueOfEachKey() throws Exception {
    final Map.Immutable<Object, Object> read =
        deserialize(proxyStream(PROXY).ints(1, 3).strings("a", "x", "b", "y", "a", "z").end());
    assertEquals(PersistentTrieMap.of("a", "z", "b", "y"), read);
    assertEquals("size", 2, read.size());
    for (String secondValue : new String[]{"x", "y"}) {
      final Map.Immutable<Object, Object> colliding = deserialize(proxyStream(PROXY).ints(1, 3)
          .strings("Aa", "x", "BB", "z", "Aa", secondValue).end());
      assertEquals("colliding key, second value " + secondValue,
          PersistentTrieMap.of("Aa", secondValue, "BB", "z"), colliding);
      assertEquals("size, colliding key, second value " + secondValue, 2, colliding.size());
    }
  }

  @Test
  public void mapWhoseKeysBecameEqualReadsBackWithTheLastValue() throws Exception {
    final Mutable first = new Mutable(1, "first");
    final Mutable second = new Mutable(2, "second");
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(first, "x", second, "y");
    second.id = 1;
    final Map.Immutable<Object, Object> copy = deserialize(serialize(map));
    assertEquals("size of the copy", 1, copy.size());
    assertEquals("value of the copy", "y", copy.get(new Mutable(1, "probe")));
    assertEquals("the key instance that the copy keeps", "first",
        copy.keySet().iterator().next().toString());

    final Map.Immutable<Object, Object> equalAfterReading = deserialize(
        serialize(PersistentTrieMap.of(new TransientId(1), "x", new TransientId(2), "y")));
    assertEquals("size of the copy of keys that are equal after reading", 1,
        equalAfterReading.size());
  }

  @Test
  public void streamThatNamesTheMapClassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedMap(), PersistentTrieMap.class);
    final java.util.Set<String> names = new TreeSet<>();
    final InvalidObjectException e = assertThrows(InvalidObjectException.class,
        () -> deserializeRecordingClasses(forged, names));
    assertTrue(e.getMessage(), e.getMessage().startsWith(
        "This release cannot read a stream that names the class "
            + PersistentTrieMap.class.getName() + "."));
    assertTrue(e.getMessage(), e.getMessage().contains("A prior release wrote this stream"));
    assertEquals("classes in the forged stream",
        java.util.Set.of(PersistentTrieMap.class.getName()), names);
  }

  @Test
  public void streamThatNamesASubclassWithoutTheMapClassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedMap(), Subclass.class);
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
        {"io.usethesource.capsule.core.PersistentTrieMap$BitmapIndexedMapNode",
            "1384402299037092119"},
        {"io.usethesource.capsule.core.PersistentTrieMap$HashCollisionMapNode",
            "6504253984791648230"}};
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
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(1, "one", 2, holder);
    holder.collection = map;
    final Object copy = deserialize(serialize(map));
    assertEquals("class of the copy", PersistentTrieMap.class, copy.getClass());
    final Map.Immutable<Object, Object> copiedMap = (Map.Immutable<Object, Object>) copy;
    assertEquals("one", copiedMap.get(1));
    final Object backReference = ((Holder) copiedMap.get(2)).collection;
    assertNotSame("the back-reference", copy, backReference);
    assertEquals("class of the back-reference", PROXY, backReference.getClass().getName());
  }

  @Test
  public void backReferenceThroughAMapTypedFieldIsRejected() {
    final TypedHolder holder = new TypedHolder();
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(1, holder);
    holder.collection = map;
    final ClassCastException e =
        assertThrows(ClassCastException.class, () -> deserialize(serialize(map)));
    assertTrue(e.getMessage(), e.getMessage().contains(PROXY));
  }

  @Test
  public void cycleThroughAValueThatStartsAtTheValueReadsBackAsACycle() throws Exception {
    final Holder holder = new Holder();
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(1, "one", 2, holder);
    holder.collection = map;
    final Holder copiedHolder = deserialize(serialize(holder));
    assertEquals("class of the collection field", PersistentTrieMap.class,
        copiedHolder.collection.getClass());
    final Map.Immutable<Object, Object> copiedMap =
        (Map.Immutable<Object, Object>) copiedHolder.collection;
    assertEquals("one", copiedMap.get(1));
    assertSame("the value that refers to the map", copiedHolder, copiedMap.get(2));
  }

  @Test
  public void keyThatIsHashedBeforeItsFieldsAreReadFailsAsInHashMap() throws Exception {
    final NamedKey key = new NamedKey("key");
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(key, 1);
    key.collection = map;
    final byte[] stream = serialize(key);
    assertThrows("reading the map", NullPointerException.class, () -> deserialize(stream));

    final NamedKey hashMapKey = new NamedKey("key");
    final java.util.HashMap<Object, Object> hashMap = new java.util.HashMap<>();
    hashMap.put(hashMapKey, 1);
    hashMapKey.collection = hashMap;
    final byte[] hashMapStream = serialize(hashMapKey);
    assertThrows("reading the java.util.HashMap", NullPointerException.class,
        () -> deserialize(hashMapStream));
  }

  @Test
  public void valueThatIsHashedBeforeItsFieldsAreReadFailsUnlikeInHashMap() throws Exception {
    final StableNamedValue value = new StableNamedValue("value");
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(1, value);
    value.collection = map;
    final byte[] stream = serialize(value);
    assertThrows("reading the map", NullPointerException.class, () -> deserialize(stream));

    final NamedElement element = new NamedElement("element");
    final Map.Immutable<Object, Object> mapOfAVector =
        PersistentTrieMap.of(1, Vector.Immutable.of(element));
    element.collection = mapOfAVector;
    final byte[] vectorStream = serialize(element);
    assertThrows("reading the map of a vector", NullPointerException.class,
        () -> deserialize(vectorStream));

    final NamedElement hashMapValue = new NamedElement("value");
    final java.util.HashMap<Object, Object> hashMap = new java.util.HashMap<>();
    hashMap.put(1, hashMapValue);
    hashMapValue.collection = hashMap;
    final NamedElement copy = deserialize(serialize(hashMapValue));
    assertSame("the value of the java.util.HashMap that is read back", copy,
        ((java.util.Map<?, ?>) copy.collection).get(1));
  }

  @Test
  public void valueWithoutAStableHashCodeIsNotHashedWhileReading() throws Exception {
    final NamedElement value = new NamedElement("value");
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(1, value);
    value.collection = map;
    final NamedElement copy = deserialize(serialize(value));
    assertEquals("class of the collection field", PersistentTrieMap.class,
        copy.collection.getClass());
    final java.util.Map<?, ?> copiedMap = (java.util.Map<?, ?>) copy.collection;
    assertSame("the value of the map that is read back", copy, copiedMap.get(1));
    assertFalse("the map that is read back caches its hash code", caches(copiedMap));
  }

  @Test
  public void mapThatHoldsItselfThroughAValueIsWrittenWithoutHashing() throws Exception {
    final List<Object> list = new ArrayList<>();
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of("l", list, "j", 1);
    list.add(map);
    assertThrows("the cycle", StackOverflowError.class, map::hashCode);
    final Map.Immutable<Object, Object> copy = deserialize(serialize(map));
    assertEquals("size of the copy", 2, copy.size());
    assertEquals("class of the back-reference", PROXY,
        ((List<?>) copy.get("l")).get(0).getClass().getName());
  }

  @Test
  public void mapWithANullValueIsNotSerializable() {
    final PersistentTrieMap<Object, Object> one =
        (PersistentTrieMap<Object, Object>) PersistentTrieMap.<Object, Object>of(1, "one");
    final PersistentTrieMap.AbstractMapNode<Object, Object> rootNode = one.getRootNode()
        .updated(null, 2, null, PersistentTrieMap.transformHashCode(2), 0,
            MapNodeResult.unchanged());
    final Map.Immutable<Object, Object> map =
        new PersistentTrieMap<>(rootNode, one.hashCode(), 2, 0);
    assertTrue("the map holds a null value", map.containsValue(null));
    final NotSerializableException e =
        assertThrows(NotSerializableException.class, () -> serialize(map));
    assertEquals("Null value in map", e.getMessage());
  }

  @Test
  public void transientIsNotSerializable() {
    final NotSerializableException e = assertThrows(NotSerializableException.class,
        () -> serialize(PersistentTrieMap.of(1, 2).asTransient()));
    assertEquals(PersistentTrieMap.TransientTrieMap.class.getName(), e.getMessage());
  }
}
