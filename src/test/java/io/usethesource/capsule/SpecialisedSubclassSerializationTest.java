/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static io.usethesource.capsule.SerializationStreams.serialize;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet;
import java.io.NotSerializableException;
import java.util.Collection;
import java.util.Iterator;
import org.junit.Test;

public class SpecialisedSubclassSerializationTest {

  private static final class SetSubclass extends AbstractSpecialisedImmutableSet<Object> {
    private static final long serialVersionUID = 1L;

    @Override
    public Set.Immutable<Object> __insert(Object key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Set.Immutable<Object> __remove(Object key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Object get(Object key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Iterator<Object> keyIterator() {
      throw new UnsupportedOperationException();
    }

    @Override
    public int size() {
      return 0;
    }

    @Override
    public Set.Transient<Object> asTransient() {
      throw new UnsupportedOperationException();
    }
  }

  private static final class MapSubclass extends AbstractSpecialisedImmutableMap<Object, Object> {
    private static final long serialVersionUID = 1L;

    @Override
    public Map.Immutable<Object, Object> __put(Object key, Object val) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Map.Immutable<Object, Object> __remove(Object key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Map.Transient<Object, Object> asTransient() {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean containsKey(Object key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean containsValue(Object value) {
      throw new UnsupportedOperationException();
    }

    @Override
    public java.util.Set<java.util.Map.Entry<Object, Object>> entrySet() {
      throw new UnsupportedOperationException();
    }

    @Override
    public Object get(Object key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Iterator<Object> keyIterator() {
      throw new UnsupportedOperationException();
    }

    @Override
    public java.util.Set<Object> keySet() {
      throw new UnsupportedOperationException();
    }

    @Override
    public int size() {
      return 0;
    }

    @Override
    public Collection<Object> values() {
      throw new UnsupportedOperationException();
    }
  }

  @Test
  public void subclassOfTheSpecialisedSetOutsideItsPackageIsNotSerializable() {
    final NotSerializableException e =
        assertThrows(NotSerializableException.class, () -> serialize(new SetSubclass()));
    assertEquals(SetSubclass.class.getName(), e.getMessage());
  }

  @Test
  public void subclassOfTheSpecialisedMapOutsideItsPackageIsNotSerializable() {
    final NotSerializableException e =
        assertThrows(NotSerializableException.class, () -> serialize(new MapSubclass()));
    assertEquals(MapSubclass.class.getName(), e.getMessage());
  }
}
