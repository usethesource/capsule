/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static java.io.ObjectStreamConstants.SC_SERIALIZABLE;
import static java.io.ObjectStreamConstants.SC_WRITE_METHOD;
import static java.io.ObjectStreamConstants.STREAM_MAGIC;
import static java.io.ObjectStreamConstants.STREAM_VERSION;
import static java.io.ObjectStreamConstants.TC_BLOCKDATA;
import static java.io.ObjectStreamConstants.TC_CLASSDESC;
import static java.io.ObjectStreamConstants.TC_ENDBLOCKDATA;
import static java.io.ObjectStreamConstants.TC_NULL;
import static java.io.ObjectStreamConstants.TC_OBJECT;
import static java.io.ObjectStreamConstants.TC_STRING;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class SerializationStreams {

  private SerializationStreams() {
  }

  public static byte[] serialize(Object value) throws IOException {
    final ByteArrayOutputStream byteSink = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(byteSink)) {
      out.writeObject(value);
    }
    return byteSink.toByteArray();
  }

  @SuppressWarnings("unchecked")
  public static <T> T deserialize(byte[] bytes) throws IOException, ClassNotFoundException {
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
      return (T) in.readObject();
    }
  }

  @SuppressWarnings("unchecked")
  public static <T> T roundTrip(T value) throws IOException, ClassNotFoundException {
    return (T) deserialize(serialize(value));
  }

  @SuppressWarnings("unchecked")
  public static <T> T deserializeRecordingClasses(byte[] bytes, Set<String> names)
      throws IOException, ClassNotFoundException {
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes)) {
      @Override
      protected Class<?> resolveClass(ObjectStreamClass desc)
          throws IOException, ClassNotFoundException {
        names.add(desc.getName());
        return super.resolveClass(desc);
      }
    }) {
      return (T) in.readObject();
    }
  }

  public static byte[] serializeAs(Serializable standIn, Class<?>... named) throws IOException {
    final List<Class<?>> standIns = new ArrayList<>();
    for (Class<?> c = standIn.getClass(); standIns.size() < named.length; c = c.getSuperclass()) {
      standIns.add(c);
    }
    final ByteArrayOutputStream byteSink = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(byteSink) {
      @Override
      protected void writeClassDescriptor(ObjectStreamClass desc) throws IOException {
        final int index = standIns.indexOf(desc.forClass());
        super.writeClassDescriptor(index < 0 ? desc : ObjectStreamClass.lookup(named[index]));
      }
    }) {
      out.writeObject(standIn);
    }
    return byteSink.toByteArray();
  }

  public static byte[] streamOfAnObjectWithoutFields(String className, long serialVersionUid)
      throws IOException {
    final ByteArrayOutputStream byteSink = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(byteSink)) {
      out.writeShort(STREAM_MAGIC);
      out.writeShort(STREAM_VERSION);
      out.writeByte(TC_OBJECT);
      out.writeByte(TC_CLASSDESC);
      out.writeUTF(className);
      out.writeLong(serialVersionUid);
      out.writeByte(SC_SERIALIZABLE);
      out.writeShort(0);
      out.writeByte(TC_ENDBLOCKDATA);
      out.writeByte(TC_NULL);
    }
    return byteSink.toByteArray();
  }

  public static ProxyStream proxyStream(String proxyClassName) {
    return new ProxyStream(proxyClassName);
  }

  public static final class ProxyStream {

    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final DataOutputStream out = new DataOutputStream(bytes);
    private final ByteArrayOutputStream block = new ByteArrayOutputStream();
    private final DataOutputStream blockOut = new DataOutputStream(block);

    private ProxyStream(String proxyClassName) {
      try {
        out.writeShort(STREAM_MAGIC);
        out.writeShort(STREAM_VERSION);
        out.writeByte(TC_OBJECT);
        out.writeByte(TC_CLASSDESC);
        out.writeUTF(proxyClassName);
        out.writeLong(1L);
        out.writeByte(SC_SERIALIZABLE | SC_WRITE_METHOD);
        out.writeShort(0);
        out.writeByte(TC_ENDBLOCKDATA);
        out.writeByte(TC_NULL);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    public ProxyStream ints(int... values) {
      try {
        for (int value : values) {
          blockOut.writeInt(value);
        }
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      return this;
    }

    public ProxyStream strings(String... values) {
      try {
        flushBlock();
        for (String value : values) {
          if (value == null) {
            out.writeByte(TC_NULL);
          } else {
            out.writeByte(TC_STRING);
            out.writeUTF(value);
          }
        }
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      return this;
    }

    public byte[] end() {
      try {
        flushBlock();
        out.writeByte(TC_ENDBLOCKDATA);
        out.flush();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      return bytes.toByteArray();
    }

    private void flushBlock() throws IOException {
      if (block.size() > 0) {
        out.writeByte(TC_BLOCKDATA);
        out.writeByte(block.size());
        block.writeTo(out);
        block.reset();
      }
    }
  }
}
