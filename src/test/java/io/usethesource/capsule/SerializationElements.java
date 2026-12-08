/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import java.io.Serializable;

public final class SerializationElements {

  private SerializationElements() {
  }

  public static final class Mutable implements Serializable {
    private static final long serialVersionUID = 1L;

    public int id;
    public final String name;

    public Mutable(int id, String name) {
      this.id = id;
      this.name = name;
    }

    @Override
    public int hashCode() {
      return id;
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof Mutable && id == ((Mutable) other).id;
    }

    @Override
    public String toString() {
      return name;
    }
  }

  public static final class TransientId implements Serializable {
    private static final long serialVersionUID = 1L;

    private final transient int id;

    public TransientId(int id) {
      this.id = id;
    }

    @Override
    public int hashCode() {
      return id;
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof TransientId && id == ((TransientId) other).id;
    }
  }

  public static final class NamedElement implements Serializable {
    private static final long serialVersionUID = 1L;

    public Object collection;
    public String name;

    public NamedElement(String name) {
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

    @Override
    public String toString() {
      return name;
    }
  }
}
