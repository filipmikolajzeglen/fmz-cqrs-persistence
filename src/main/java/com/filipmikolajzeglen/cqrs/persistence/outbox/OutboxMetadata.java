package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonToken;
import com.filipmikolajzeglen.cqrs.core.ContextKey;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Flat JSON strings only. Never invoke the application's event mapper or deserialize Java types. */
public final class OutboxMetadata
{
   private static final Set<Class<?>> TYPES = Set.of(String.class, UUID.class, Boolean.class, Integer.class, Long.class);
   private static final JsonFactory JSON = new JsonFactory();
   private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9._-]{0,63}");
   private static final int MAX_BYTES = 4096;

   private OutboxMetadata() {}

   /** A single set of names and scalar types is used for both export and import. */
   public static List<ContextKey<?>> keys(ContextKey<?>... keys)
   {
      List<ContextKey<?>> selected = List.of(keys);
      var names = new HashSet<String>();
      for (var key : selected)
      {
         checkName(key.name());
         if (!names.add(key.name()) || !TYPES.contains(key.type()))
         {
            throw new IllegalArgumentException("Duplicate or unsupported message context key " + key.name());
         }
      }
      return selected;
   }

   public static byte[] toHeader(Map<String, String> values)
   {
      String json = encode(values);
      return json == null ? null : json.getBytes(UTF_8);
   }

   public static Map<String, String> fromHeader(byte[] bytes)
   {
      if (bytes == null || bytes.length > MAX_BYTES)
      {
         throw invalid();
      }
      try
      {
         return decode(UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
      }
      catch (CharacterCodingException failure)
      {
         throw invalid();
      }
   }

   private static void checkName(String name)
   {
      if (!NAME.matcher(name).matches())
      {
         throw new IllegalArgumentException("Invalid outbox metadata key");
      }
   }

   private static void checkSize(String json)
   {
      if (json.length() > MAX_BYTES || json.getBytes(UTF_8).length > MAX_BYTES)
      {
         throw new IllegalArgumentException("Outbox metadata exceeds " + MAX_BYTES + " UTF-8 bytes");
      }
   }

   static String encode(Map<String, String> values)
   {
      if (values.isEmpty())
      {
         return null;
      }
      var output = new StringWriter();
      var encoder = UTF_8.newEncoder();
      try (var writer = JSON.createGenerator(output))
      {
         writer.writeStartObject();
         for (var entry : values.entrySet())
         {
            checkName(entry.getKey());
            String value = entry.getValue();
            if (value.length() > MAX_BYTES || !encoder.canEncode(value))
            {
               throw new IllegalArgumentException("Invalid or oversized outbox metadata value");
            }
            writer.writeStringField(entry.getKey(), value);
         }
         writer.writeEndObject();
      }
      catch (IOException failure)
      {
         throw new UncheckedIOException("Cannot encode outbox metadata", failure);
      }
      String json = output.toString();
      checkSize(json);
      return json;
   }

   static Map<String, String> decode(String json)
   {
      if (json == null)
      {
         return Map.of();
      }
      checkSize(json);
      var values = new HashMap<String, String>();
      var encoder = UTF_8.newEncoder();
      try (var parser = JSON.createParser(json))
      {
         if (parser.nextToken() != JsonToken.START_OBJECT)
         {
            throw invalid();
         }
         while (parser.nextToken() != JsonToken.END_OBJECT)
         {
            if (parser.currentToken() != JsonToken.FIELD_NAME || parser.nextToken() != JsonToken.VALUE_STRING)
            {
               throw invalid();
            }
            String name = parser.currentName();
            checkName(name);
            String value = parser.getText();
            if (!encoder.canEncode(value) || values.putIfAbsent(name, value) != null)
            {
               throw invalid();
            }
         }
         if (parser.nextToken() != null)
         {
            throw invalid();
         }
         return Map.copyOf(values);
      }
      catch (IOException failure)
      {
         throw invalid();
      }
   }

   private static IllegalArgumentException invalid()
   {
      return new IllegalArgumentException("Expected a JSON object of unique string attributes in outbox metadata");
   }
}
