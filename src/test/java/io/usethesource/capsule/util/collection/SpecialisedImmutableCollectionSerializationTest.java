/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.util.collection;

import static io.usethesource.capsule.SerializationStreams.deserialize;
import static io.usethesource.capsule.SerializationStreams.deserializeRecordingClasses;
import static io.usethesource.capsule.SerializationStreams.proxyStream;
import static io.usethesource.capsule.SerializationStreams.serialize;
import static io.usethesource.capsule.SerializationStreams.serializeAs;
import static io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap.entryOf;
import static io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap.mapOf;
import static io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet.setOf;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.SerializationElements.Mutable;
import io.usethesource.capsule.SerializationElements.NamedElement;
import io.usethesource.capsule.SerializationElements.TransientId;
import io.usethesource.capsule.SerializationStreams.ProxyStream;
import io.usethesource.capsule.Set;
import java.io.InvalidObjectException;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.TreeSet;
import org.junit.Test;

public class SpecialisedImmutableCollectionSerializationTest {

  private static final String SET_PROXY =
      "io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet$SerializationProxy";

  private static final String MAP_PROXY =
      "io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap$SerializationProxy";

  private static class ForgedAbstractCollection implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  private static final class ForgedCollection extends ForgedAbstractCollection {
    private static final long serialVersionUID = 1L;
  }

  private static final class Holder implements Serializable {
    private static final long serialVersionUID = 1L;
    Object collection;
  }

  private static final class TypedSetHolder implements Serializable {
    private static final long serialVersionUID = 1L;
    Set.Immutable<?> collection;
  }

  private static final class TypedMapHolder implements Serializable {
    private static final long serialVersionUID = 1L;
    Map.Immutable<?, ?> collection;
  }

  private static List<Set.Immutable<Object>> sets() {
    return List.of(setOf(), setOf(1), setOf(1, 2), setOf(1, 2, 3), setOf(1, 2, 3, 4),
        setOf(1, 2, 3, 4, 5));
  }

  private static List<Map.Immutable<Object, Object>> maps() {
    return List.of(mapOf(), mapOf(1, "a"), mapOf(1, "a", 2, "b"), mapOf(1, "a", 2, "b", 3, "c"),
        mapOf(1, "a", 2, "b", 3, "c", 4, "d"), mapOf(1, "a", 2, "b", 3, "c", 4, "d", 5, "e"));
  }

  @Test
  public void serializationRoundTripPreservesEmptySingletonIdentity() throws Exception {
    assertSame("the empty set read back", setOf(), deserialize(serialize(setOf())));
    assertSame("the empty map read back", mapOf(), deserialize(serialize(mapOf())));
  }

  @Test
  public void serializationRoundTripOfEverySetArity() throws Exception {
    for (Set.Immutable<Object> set : sets()) {
      final String name = set.getClass().getSimpleName();
      final Object read = deserialize(serialize(set));
      assertEquals(name + " class", set.getClass(), read.getClass());
      final Set.Immutable<Object> copy = (Set.Immutable<Object>) read;
      assertEquals(name, set, copy);
      assertEquals(name + " hash code", set.hashCode(), copy.hashCode());
      assertEquals(name + " iteration order", new ArrayList<>(set), new ArrayList<>(copy));
    }
  }

  @Test
  public void serializationRoundTripOfEveryMapArity() throws Exception {
    for (Map.Immutable<Object, Object> map : maps()) {
      final String name = map.getClass().getSimpleName();
      final Object read = deserialize(serialize(map));
      assertEquals(name + " class", map.getClass(), read.getClass());
      final Map.Immutable<Object, Object> copy = (Map.Immutable<Object, Object>) read;
      assertEquals(name, map, copy);
      assertEquals(name + " hash code", map.hashCode(), copy.hashCode());
      assertEquals(name + " iteration order", new ArrayList<>(map.entrySet()),
          new ArrayList<>(copy.entrySet()));
    }
  }

  @Test
  public void serializationRoundTripKeepsNullElements() throws Exception {
    final List<Set.Immutable<Object>> sets = List.of(setOf((Object) null), setOf(1, null),
        setOf(1, 2, 3, 4, null));
    for (Set.Immutable<Object> set : sets) {
      final Set.Immutable<Object> copy = deserialize(serialize(set));
      assertEquals(set.getClass().getSimpleName() + " class", set.getClass(), copy.getClass());
      assertEquals(set.getClass().getSimpleName(), new ArrayList<>(set), new ArrayList<>(copy));
    }
    final List<Map.Immutable<Object, Object>> maps = List.of(mapOf(null, null),
        mapOf(1, null, null, "b"), mapOf(1, null, 2, null, 3, "c", 4, null, null, null));
    for (Map.Immutable<Object, Object> map : maps) {
      final Map.Immutable<Object, Object> copy = deserialize(serialize(map));
      assertEquals(map.getClass().getSimpleName() + " class", map.getClass(), copy.getClass());
      assertEquals(map.getClass().getSimpleName(), entries(map), entries(copy));
    }
  }

  @Test
  public void mapEntriesKeepTheirDefaultForm() throws Exception {
    final java.util.Map.Entry<Object, Object> entry = entryOf(1, "a");
    final java.util.Set<String> names = new TreeSet<>();
    final Object copy = deserializeRecordingClasses(serialize(entry), names);
    assertEquals(entry, copy);
    assertEquals("classes in the stream", java.util.Set.of(MapEntry.class.getName(),
        Integer.class.getName(), Number.class.getName()), names);
  }

  @Test
  public void serializedFormIsTheFormatVersionTheSizeAndTheElements() throws Exception {
    final byte[] setForm = proxyStream(SET_PROXY).ints(1, 3).strings("a", "b", "c").end();
    assertArrayEquals(setForm, serialize(setOf("a", "b", "c")));
    assertEquals(setOf("a", "b", "c"), deserialize(setForm));

    final byte[] mapForm =
        proxyStream(MAP_PROXY).ints(1, 2).strings("a", "x", "b", "y").end();
    assertArrayEquals(mapForm, serialize(mapOf("a", "x", "b", "y")));
    assertEquals(mapOf("a", "x", "b", "y"), deserialize(mapForm));

    assertArrayEquals(proxyStream(SET_PROXY).ints(1, 0).end(), serialize(setOf()));
    assertArrayEquals(proxyStream(MAP_PROXY).ints(1, 0).end(), serialize(mapOf()));
  }

  @Test
  public void serializedFormNamesOnlyTheProxyAndTheElementClasses() throws Exception {
    final java.util.Set<String> setNames = new TreeSet<>();
    deserializeRecordingClasses(serialize(setOf(1, 2, 3)), setNames);
    assertEquals("classes in the set stream",
        java.util.Set.of(SET_PROXY, Integer.class.getName(), Number.class.getName()), setNames);
    final java.util.Set<String> mapNames = new TreeSet<>();
    deserializeRecordingClasses(serialize(mapOf(1, "a", 2, "b")), mapNames);
    assertEquals("classes in the map stream",
        java.util.Set.of(MAP_PROXY, Integer.class.getName(), Number.class.getName()), mapNames);
  }

  @Test
  public void serialVersionUidsKeepTheValuesOfRelease072() throws Exception {
    final java.util.Map<String, Long> expected = new LinkedHashMap<>();
    expected.put("AbstractSpecialisedImmutableSet", 1400349751197528499L);
    expected.put("Set0", -2254698396860147407L);
    expected.put("Set1", -7835735166411930799L);
    expected.put("Set2", -1475462459243821122L);
    expected.put("Set3", -4341389875956226613L);
    expected.put("Set4", 8851904014884215652L);
    expected.put("Set5", -2479430080444910165L);
    expected.put("AbstractSpecialisedImmutableMap", -910378632838855956L);
    expected.put("Map0", 1213531834723560943L);
    expected.put("Map1", 3209358545638144388L);
    expected.put("Map2", 7356816011098628757L);
    expected.put("Map3", -1694212254371671470L);
    expected.put("Map4", -109237555388188225L);
    expected.put("Map5", -8139753245139139420L);
    expected.put("MapEntry", 650965248861797105L);
    for (java.util.Map.Entry<String, Long> entry : expected.entrySet()) {
      final Class<?> c = Class.forName(
          "io.usethesource.capsule.util.collection." + entry.getKey());
      assertEquals("serialVersionUID of " + entry.getKey(), (long) entry.getValue(),
          ObjectStreamClass.lookup(c).getSerialVersionUID());
    }
  }

  @Test
  public void specialisedClassesHaveNoSerializedFieldsOutsideTheirSubclasses() {
    for (Class<?> c : new Class<?>[]{AbstractSpecialisedImmutableSet.class,
        AbstractSpecialisedImmutableMap.class}) {
      assertEquals("serialized fields of " + c.getSimpleName(), 0,
          ObjectStreamClass.lookup(c).getFields().length);
    }
  }

  @Test
  public void streamWithAnUnknownFormatVersionIsRejected() {
    for (int version : new int[]{Integer.MIN_VALUE, -1, 0, 2}) {
      final byte[] setForm = proxyStream(SET_PROXY).ints(version, 1).strings("a").end();
      assertEquals("Unsupported serialized set format version " + version,
          assertThrows(InvalidObjectException.class, () -> deserialize(setForm)).getMessage());
      final byte[] mapForm = proxyStream(MAP_PROXY).ints(version, 1).strings("a", "x").end();
      assertEquals("Unsupported serialized map format version " + version,
          assertThrows(InvalidObjectException.class, () -> deserialize(mapForm)).getMessage());
    }
  }

  @Test
  public void streamWithASizeOutsideZeroToFiveIsRejected() {
    assertEquals("Negative serialized set size -1", assertThrows(InvalidObjectException.class,
        () -> deserialize(proxyStream(SET_PROXY).ints(1, -1).end())).getMessage());
    assertEquals("Negative serialized map size -1", assertThrows(InvalidObjectException.class,
        () -> deserialize(proxyStream(MAP_PROXY).ints(1, -1).end())).getMessage());
    final ProxyStream set = proxyStream(SET_PROXY).ints(1, 6).strings("a", "b", "c", "d", "e",
        "f");
    assertEquals("Serialized specialised set size 6 exceeds 5",
        assertThrows(InvalidObjectException.class, () -> deserialize(set.end())).getMessage());
    final ProxyStream map = proxyStream(MAP_PROXY).ints(1, 6);
    for (String key : new String[]{"a", "b", "c", "d", "e", "f"}) {
      map.strings(key, key);
    }
    assertEquals("Serialized specialised map size 6 exceeds 5",
        assertThrows(InvalidObjectException.class, () -> deserialize(map.end())).getMessage());
  }

  @Test
  public void streamWithFewerElementsThanItsSizeIsRejected() {
    assertThrows("set", ObjectStreamException.class,
        () -> deserialize(proxyStream(SET_PROXY).ints(1, 3).strings("a", "b").end()));
    assertThrows("map", ObjectStreamException.class,
        () -> deserialize(proxyStream(MAP_PROXY).ints(1, 2).strings("a", "x", "b").end()));
  }

  @Test
  public void streamWithDuplicatesReadsBackAtTheSmallerArity() throws Exception {
    for (int size = 2; size <= 5; size++) {
      for (int first = 0; first < size; first++) {
        for (int second = first + 1; second < size; second++) {
          final String[] keys = new String[size];
          for (int i = 0; i < size; i++) {
            keys[i] = "k" + i;
          }
          keys[second] = keys[first];
          final String name = "size " + size + ", " + Arrays.toString(keys);
          final List<Object> distinct = new ArrayList<>(new LinkedHashSet<>(Arrays.asList(keys)));

          final Set.Immutable<Object> set =
              deserialize(proxyStream(SET_PROXY).ints(1, size).strings(keys).end());
          assertEquals(name + " set class", specialisedSetOf(distinct).getClass(), set.getClass());
          assertEquals(name + " set elements", distinct, new ArrayList<>(set));

          final ProxyStream mapForm = proxyStream(MAP_PROXY).ints(1, size);
          final java.util.Map<Object, Object> expected = new LinkedHashMap<>();
          for (int i = 0; i < size; i++) {
            mapForm.strings(keys[i], "v" + i);
            expected.put(keys[i], "v" + i);
          }
          final Map.Immutable<Object, Object> map = deserialize(mapForm.end());
          assertEquals(name + " map class",
              specialisedMapOf(new ArrayList<>(expected.entrySet())).getClass(), map.getClass());
          assertEquals(name + " map entries", new ArrayList<>(expected.entrySet()), entries(map));
        }
      }
    }
  }

  @Test
  public void streamWithADuplicateAndANullAtTheEndReadsBackWithTheNull() throws Exception {
    final Set.Immutable<Object> set =
        deserialize(proxyStream(SET_PROXY).ints(1, 3).strings("a", "a", null).end());
    assertEquals("set class", setOf("a", null).getClass(), set.getClass());
    assertEquals(Arrays.asList("a", null), new ArrayList<>(set));
    final Map.Immutable<Object, Object> map = deserialize(
        proxyStream(MAP_PROXY).ints(1, 3).strings("a", "x", "a", "y", null, "z").end());
    assertEquals("map class", mapOf("a", "y", null, "z").getClass(), map.getClass());
    assertEquals(entries(mapOf("a", "y", null, "z")), entries(map));
  }

  @Test
  public void collectionsWhoseElementsBecameEqualReadBackAtTheSmallerArity() throws Exception {
    final Mutable first = new Mutable(1, "first");
    final Mutable second = new Mutable(2, "second");
    final Set.Immutable<Object> set = setOf(first, second, 3);
    second.id = 1;
    final Set.Immutable<Object> copy = deserialize(serialize(set));
    assertEquals("set class", setOf(1, 2).getClass(), copy.getClass());
    assertEquals("set elements", "[first, 3]", new ArrayList<>(copy).toString());

    final Mutable firstKey = new Mutable(1, "first");
    final Mutable secondKey = new Mutable(2, "second");
    final Map.Immutable<Object, Object> map = mapOf(firstKey, "x", secondKey, "y");
    secondKey.id = 1;
    final Map.Immutable<Object, Object> mapCopy = deserialize(serialize(map));
    assertEquals("map class", mapOf(1, "a").getClass(), mapCopy.getClass());
    final java.util.Map.Entry<Object, Object> entry = entries(mapCopy).get(0);
    assertEquals("the key instance that the map keeps", "first", entry.getKey().toString());
    assertEquals("the value that the map keeps", "y", entry.getValue());

    final Set.Immutable<Object> equalAfterReading =
        deserialize(serialize(setOf(new TransientId(1), new TransientId(2))));
    assertEquals("class of the copy of elements that are equal after reading",
        setOf(1).getClass(), equalAfterReading.getClass());
  }

  @Test
  public void streamWithANullBeforeTheLastElementIsRejected() {
    for (int size = 2; size <= 5; size++) {
      for (int position = 0; position < size - 1; position++) {
        final String[] keys = new String[size];
        for (int i = 0; i < size; i++) {
          keys[i] = i == position ? null : "k" + i;
        }
        final String name = "size " + size + ", " + Arrays.toString(keys);
        final byte[] setForm = proxyStream(SET_PROXY).ints(1, size).strings(keys).end();
        assertEquals(name, "Null element before the last element in serialized set",
            assertThrows(name, InvalidObjectException.class, () -> deserialize(setForm))
                .getMessage());
        final ProxyStream mapForm = proxyStream(MAP_PROXY).ints(1, size);
        for (String key : keys) {
          mapForm.strings(key, "v");
        }
        final byte[] mapBytes = mapForm.end();
        assertEquals(name, "Null key before the last key in serialized map",
            assertThrows(name, InvalidObjectException.class, () -> deserialize(mapBytes))
                .getMessage());
      }
    }
    final byte[] twoNulls = proxyStream(SET_PROXY).ints(1, 2).strings(null, null).end();
    assertEquals("Null element before the last element in serialized set",
        assertThrows(InvalidObjectException.class, () -> deserialize(twoNulls)).getMessage());
  }

  @Test
  public void elementThatIsComparedBeforeItsFieldsAreReadFailsAsInHashSet() throws Exception {
    final NamedElement first = new NamedElement("first");
    final NamedElement second = new NamedElement("second");
    final Set.Immutable<Object> set = setOf(first, second);
    first.collection = set;
    second.collection = set;
    final byte[] stream = serialize(first);
    assertThrows("reading the set", NullPointerException.class, () -> deserialize(stream));

    final NamedElement firstKey = new NamedElement("first");
    final NamedElement secondKey = new NamedElement("second");
    final Map.Immutable<Object, Object> map = mapOf(firstKey, 1, secondKey, 2);
    firstKey.collection = map;
    secondKey.collection = map;
    final byte[] mapStream = serialize(firstKey);
    assertThrows("reading the map", NullPointerException.class, () -> deserialize(mapStream));

    final NamedElement hashSetFirst = new NamedElement("first");
    final NamedElement hashSetSecond = new NamedElement("second");
    final java.util.HashSet<Object> hashSet = new java.util.HashSet<>();
    hashSet.add(hashSetFirst);
    hashSet.add(hashSetSecond);
    hashSetFirst.collection = hashSet;
    hashSetSecond.collection = hashSet;
    final byte[] hashSetStream = serialize(hashSetFirst);
    assertThrows("reading the java.util.HashSet", NullPointerException.class,
        () -> deserialize(hashSetStream));
  }

  @Test
  public void singleElementThatIsReadBeforeItsFieldsReadsBackAsACycle() throws Exception {
    final NamedElement element = new NamedElement("element");
    final Set.Immutable<Object> set = setOf(element);
    element.collection = set;
    final NamedElement copy = deserialize(serialize(element));
    assertEquals("element", copy.name);
    final Set.Immutable<Object> copiedSet = (Set.Immutable<Object>) copy.collection;
    assertEquals("class of the copied set", set.getClass(), copiedSet.getClass());
    assertSame("the element of the copied set", copy, copiedSet.iterator().next());
  }

  @Test
  public void streamThatNamesASpecialisedClassIsRejected() throws Exception {
    final Class<?>[][] families = {
        {AbstractSpecialisedImmutableSet.class, setOf(1, 2, 3).getClass()},
        {AbstractSpecialisedImmutableMap.class, mapOf(1, "a").getClass()}};
    for (Class<?>[] family : families) {
      final Class<?> base = family[0];
      final Class<?> concrete = family[1];
      final String name = concrete.getSimpleName();
      final String message =
          "This release cannot read a stream that names the class " + concrete.getName() + ".";

      final byte[] withBase = serializeAs(new ForgedCollection(), concrete, base);
      final java.util.Set<String> names = new TreeSet<>();
      final InvalidObjectException e = assertThrows(name + " with its superclass",
          InvalidObjectException.class, () -> deserializeRecordingClasses(withBase, names));
      assertTrue(e.getMessage(), e.getMessage().startsWith(message));
      assertTrue(e.getMessage(), e.getMessage().contains("A prior release wrote this stream"));
      assertEquals("classes in the forged stream of " + name,
          java.util.Set.of(concrete.getName(), base.getName()), names);

      final byte[] withoutBase = serializeAs(new ForgedAbstractCollection(), concrete);
      final InvalidObjectException withoutBaseException = assertThrows(
          name + " without its superclass", InvalidObjectException.class,
          () -> deserialize(withoutBase));
      assertTrue(withoutBaseException.getMessage(),
          withoutBaseException.getMessage().startsWith(message));
    }
  }

  @Test
  public void backReferenceFromAnElementReadsAsTheProxy() throws Exception {
    final Holder holder = new Holder();
    final Set.Immutable<Object> set = setOf(1, holder);
    holder.collection = set;
    final Set.Immutable<Object> copy = deserialize(serialize(set));
    assertEquals("class of the copy", set.getClass(), copy.getClass());
    final Holder copiedHolder =
        (Holder) copy.stream().filter(Holder.class::isInstance).findFirst().get();
    assertNotSame("the back-reference", copy, copiedHolder.collection);
    assertEquals("class of the back-reference", SET_PROXY,
        copiedHolder.collection.getClass().getName());

    final Holder valueHolder = new Holder();
    final Map.Immutable<Object, Object> map = mapOf(1, valueHolder);
    valueHolder.collection = map;
    final Map.Immutable<Object, Object> mapCopy = deserialize(serialize(map));
    assertEquals("class of the back-reference from a value", MAP_PROXY,
        ((Holder) mapCopy.get(1)).collection.getClass().getName());
  }

  @Test
  public void backReferenceThroughACollectionTypedFieldIsRejected() {
    final TypedSetHolder holder = new TypedSetHolder();
    final Set.Immutable<Object> set = setOf(1, holder);
    holder.collection = set;
    final ClassCastException e =
        assertThrows("set", ClassCastException.class, () -> deserialize(serialize(set)));
    assertTrue(e.getMessage(), e.getMessage().contains(SET_PROXY));

    final TypedMapHolder valueHolder = new TypedMapHolder();
    final Map.Immutable<Object, Object> map = mapOf(1, valueHolder);
    valueHolder.collection = map;
    final ClassCastException mapException =
        assertThrows("map", ClassCastException.class, () -> deserialize(serialize(map)));
    assertTrue(mapException.getMessage(), mapException.getMessage().contains(MAP_PROXY));
  }

  private static Set.Immutable<Object> specialisedSetOf(List<Object> keys) {
    switch (keys.size()) {
      case 1:
        return AbstractSpecialisedImmutableSet.setOf(keys.get(0));
      case 2:
        return AbstractSpecialisedImmutableSet.setOf(keys.get(0), keys.get(1));
      case 3:
        return AbstractSpecialisedImmutableSet.setOf(keys.get(0), keys.get(1), keys.get(2));
      default:
        return AbstractSpecialisedImmutableSet.setOf(keys.get(0), keys.get(1), keys.get(2),
            keys.get(3));
    }
  }

  private static Map.Immutable<Object, Object> specialisedMapOf(
      List<java.util.Map.Entry<Object, Object>> entries) {
    Map.Immutable<Object, Object> map = AbstractSpecialisedImmutableMap.mapOf();
    for (java.util.Map.Entry<Object, Object> entry : entries) {
      map = map.__put(entry.getKey(), entry.getValue());
    }
    return map;
  }

  private static List<java.util.Map.Entry<Object, Object>> entries(
      Map.Immutable<Object, Object> map) {
    final List<java.util.Map.Entry<Object, Object>> entries = new ArrayList<>();
    map.entryIterator().forEachRemaining(entries::add);
    return entries;
  }
}
