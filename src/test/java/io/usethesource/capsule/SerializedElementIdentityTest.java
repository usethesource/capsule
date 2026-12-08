/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static io.usethesource.capsule.SerializationStreams.deserialize;
import static io.usethesource.capsule.SerializationStreams.serialize;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

import io.usethesource.capsule.core.PersistentBidirectionalTrieSetMultimap;
import io.usethesource.capsule.core.PersistentTrieMap;
import io.usethesource.capsule.core.PersistentTrieSet;
import io.usethesource.capsule.core.PersistentTrieSetMultimap;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class SerializedElementIdentityTest {

  private static <T> T only(Iterable<T> iterable) {
    final List<T> items = new ArrayList<>();
    iterable.forEach(items::add);
    assertEquals("items of " + iterable, 1, items.size());
    return items.get(0);
  }

  @Test
  public void elementSharedByCollectionsInOneStreamReadsBackAsOneInstance() throws Exception {
    final String shared = new String("shared");
    final SetMultimap.Transient<Object, Object> multimapBuilder =
        PersistentTrieSetMultimap.transientOf();
    multimapBuilder.__insert(shared, shared);
    final BinaryRelation.Transient<Object, Object> relationBuilder =
        PersistentBidirectionalTrieSetMultimap.transientOf();
    relationBuilder.__insert(shared, shared);
    final List<Object> stream = List.of(shared, PersistentTrieSet.of(shared),
        PersistentTrieMap.of(shared, shared), multimapBuilder.freeze(), relationBuilder.freeze(),
        AbstractSpecialisedImmutableSet.setOf(shared),
        AbstractSpecialisedImmutableMap.mapOf(shared, shared));

    final List<Object> copy = deserialize(serialize(stream));
    final Object element = copy.get(0);
    assertNotSame("the element read back", shared, element);
    assertEquals("the element read back", shared, element);
    final Set.Immutable<Object> set = (Set.Immutable<Object>) copy.get(1);
    assertSame("element of the set", element, set.get("shared"));
    final Map.Immutable<Object, Object> map = (Map.Immutable<Object, Object>) copy.get(2);
    assertSame("key of the map", element, only(map.keySet()));
    assertSame("value of the map", element, map.get("shared"));
    final SetMultimap.Immutable<Object, Object> multimap =
        (SetMultimap.Immutable<Object, Object>) copy.get(3);
    assertSame("key of the multimap", element, only(multimap.keySet()));
    assertSame("value of the multimap", element, only(multimap.get("shared")));
    final BinaryRelation.Immutable<Object, Object> relation =
        (BinaryRelation.Immutable<Object, Object>) copy.get(4);
    assertSame("key of the relation", element, only(relation.keySet()));
    assertSame("value of the relation", element, only(relation.get("shared")));
    assertSame("key of the inverse", element, only(relation.inverse().keySet()));
    assertSame("value of the inverse", element, only(relation.inverse().get("shared")));
    assertSame("element of the specialised set", element,
        only((Set.Immutable<Object>) copy.get(5)));
    final Map.Immutable<Object, Object> specialisedMap =
        (Map.Immutable<Object, Object>) copy.get(6);
    assertSame("key of the specialised map", element, only(specialisedMap.keySet()));
    assertSame("value of the specialised map", element, specialisedMap.get("shared"));
  }

  @Test
  public void equalButDistinctElementsKeepTheirInstances() throws Exception {
    final String key = new String("k");
    final String value = new String("k");
    final String element = new String("k");
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(key, value);
    final Set.Immutable<Object> set = PersistentTrieSet.of(element);
    final SetMultimap.Transient<Object, Object> multimapBuilder =
        PersistentTrieSetMultimap.transientOf();
    multimapBuilder.__insert(key, value);

    final List<Object> copy = deserialize(serialize(List.of(map, set, multimapBuilder.freeze(),
        key, value, element)));
    final Object copiedKey = copy.get(3);
    final Object copiedValue = copy.get(4);
    final Object copiedElement = copy.get(5);
    assertNotSame("copied key and value", copiedKey, copiedValue);
    assertNotSame("copied key and element", copiedKey, copiedElement);

    final Map.Immutable<Object, Object> copiedMap = (Map.Immutable<Object, Object>) copy.get(0);
    assertSame("key of the map", copiedKey, only(copiedMap.keySet()));
    assertSame("value of the map", copiedValue, copiedMap.get(copiedElement));
    final Set.Immutable<Object> copiedSet = (Set.Immutable<Object>) copy.get(1);
    assertSame("element of the set", copiedElement, copiedSet.get(copiedKey));
    final SetMultimap.Immutable<Object, Object> copiedMultimap =
        (SetMultimap.Immutable<Object, Object>) copy.get(2);
    assertSame("key of the multimap", copiedKey, only(copiedMultimap.keySet()));
    assertSame("value of the multimap", copiedValue, only(copiedMultimap.get(copiedElement)));
  }

  @Test
  public void collectionReferencedTwiceInOneStreamReadsBackAsOneCollection() throws Exception {
    final Set.Immutable<Object> set = PersistentTrieSet.of(1, 2, 3);
    final Map.Immutable<Object, Object> map = PersistentTrieMap.of(1, set, 2, set);
    final List<Object> copy = deserialize(serialize(List.of(set, map, set, map)));
    assertSame("the set", copy.get(0), copy.get(2));
    assertSame("the map", copy.get(1), copy.get(3));
    final Map.Immutable<Object, Object> copiedMap = (Map.Immutable<Object, Object>) copy.get(1);
    assertSame("the set as a value of the map", copy.get(0), copiedMap.get(1));
    assertSame("the set as another value of the map", copy.get(0), copiedMap.get(2));
  }
}
