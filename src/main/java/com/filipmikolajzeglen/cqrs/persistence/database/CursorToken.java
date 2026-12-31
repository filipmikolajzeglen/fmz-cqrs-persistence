package com.filipmikolajzeglen.cqrs.persistence.database;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.invoke.MethodType;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.ParameterizedType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import com.filipmikolajzeglen.cqrs.core.Order.Direction;
import com.filipmikolajzeglen.values.jpa.ValueConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.metamodel.SingularAttribute;

/** URL-safe position, not a credential. Only the server's metamodel chooses a decoder. */
final class CursorToken
{
   private static final int MAX_LENGTH = 16_384;
   private final String scope;
   private final List<Codec> codecs;

   CursorToken(Class<?> entity, Map<String, Direction> sorting, List<SingularAttribute<?, ?>> attributes)
   {
      scope = "1:" + entity.getName() + ":" + sorting;
      codecs = attributes.stream().map(Codec::of).toList();
   }

   record Position(boolean backwards, List<Object> values) {}

   String encode(List<Object> values, boolean backwards)
   {
      var bytes = new ByteArrayOutputStream();
      try (var out = new DataOutputStream(bytes))
      {
         // Leave the original forward format unchanged.
         out.writeUTF(backwards ? "before:" + scope : scope);
         for (int i = 0; i < codecs.size(); i++)
         {
            var value = values.get(i);
            out.writeBoolean(value != null);
            if (value != null)
            {
               out.writeUTF(codecs.get(i).write().apply(value));
            }
         }
      }
      catch (IOException ex)
      {
         throw new IllegalArgumentException("Cannot encode cursor", ex);
      }
      String result = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
      if (result.length() > MAX_LENGTH)
      {
         throw new IllegalArgumentException("Cursor keys are too large");
      }
      return result;
   }

   Position decode(String token)
   {
      if (token.length() > MAX_LENGTH)
      {
         throw new IllegalArgumentException("Cursor too large");
      }
      byte[] bytes = Base64.getUrlDecoder().decode(token);
      if (!token.equals(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)))
      {
         throw new IllegalArgumentException("Expected unpadded URL-safe Base64");
      }
      try (var in = new DataInputStream(new ByteArrayInputStream(bytes)))
      {
         String header = in.readUTF();
         boolean backwards = header.equals("before:" + scope);
         if (!backwards && !header.equals(scope))
         {
            throw new IllegalArgumentException("Cursor does not match the entity and ordering");
         }
         var values = new ArrayList<>();
         for (var codec : codecs)
         {
            values.add(switch (in.readUnsignedByte())
            {
               case 0 -> null;
               case 1 -> codec.read().apply(in.readUTF());
               default -> throw new IllegalArgumentException("Invalid cursor marker");
            });
         }
         if (in.available() != 0)
         {
            throw new IllegalArgumentException("Unexpected trailing cursor data");
         }
         return new Position(backwards, values);
      }
      catch (IOException | java.time.DateTimeException ex)
      {
         throw new IllegalArgumentException("Invalid cursor", ex);
      }
   }

   private record Codec(Function<Object, String> write, Function<String, ?> read)
   {
      private static final Map<Class<?>, Function<String, ?>> READERS = Map.ofEntries(
            Map.entry(String.class, Function.identity()),
            Map.entry(Long.class, Long::valueOf), Map.entry(Integer.class, Integer::valueOf),
            Map.entry(Short.class, Short::valueOf), Map.entry(Byte.class, Byte::valueOf),
            Map.entry(BigDecimal.class, BigDecimal::new), Map.entry(BigInteger.class, BigInteger::new),
            Map.entry(Double.class, Double::valueOf), Map.entry(Float.class, Float::valueOf),
            Map.entry(UUID.class, UUID::fromString), Map.entry(Instant.class, Instant::parse),
            Map.entry(LocalDate.class, LocalDate::parse), Map.entry(LocalDateTime.class, LocalDateTime::parse),
            Map.entry(LocalTime.class, LocalTime::parse), Map.entry(OffsetDateTime.class, OffsetDateTime::parse),
            Map.entry(OffsetTime.class, OffsetTime::parse),
            Map.entry(Boolean.class, text -> switch (text)
            {
               case "true" -> true;
               case "false" -> false;
               default -> throw new IllegalArgumentException("Invalid boolean cursor value");
            }));

      static Codec of(SingularAttribute<?, ?> attribute)
      {
         if (attribute.getJavaMember() instanceof AnnotatedElement member)
         {
            var mapping = member.getAnnotation(Convert.class);
            if (mapping != null && !mapping.disableConversion() && ValueConverter.class.isAssignableFrom(mapping.converter()))
            {
               return converted(mapping.converter());
            }
         }
         Class<?> type = MethodType.methodType(attribute.getJavaType()).wrap().returnType();
         if (type.isEnum())
         {
            return new Codec(value -> ((Enum<?>) value).name(), text -> enumValue(type, text));
         }
         return new Codec(Object::toString, reader(type));
      }

      @SuppressWarnings({"unchecked", "rawtypes"})
      private static Object enumValue(Class<?> type, String text)
      {
         return Enum.valueOf((Class) type, text);
      }

      private static Function<String, ?> reader(Class<?> type)
      {
         var read = READERS.get(type);
         if (read == null)
         {
            throw new IllegalArgumentException("Unsupported cursor type: " + type.getName());
         }
         return read;
      }

      @SuppressWarnings("unchecked")
      private static Codec converted(Class<?> type)
      {
         if (!(type.getGenericSuperclass() instanceof ParameterizedType parent)
               || parent.getRawType() != ValueConverter.class
               || !(parent.getActualTypeArguments()[1] instanceof Class<?> column))
         {
            throw new IllegalArgumentException("Expected a concrete ValueConverter for " + type.getName());
         }
         try
         {
            var converter = (ValueConverter<Object, Object>) type.getConstructor().newInstance();
            var parse = reader(column);
            return new Codec(value -> converter.convertToDatabaseColumn(value).toString(),
                  text -> converter.convertToEntityAttribute(parse.apply(text)));
         }
         catch (ReflectiveOperationException ex)
         {
            throw new IllegalArgumentException("Expected a public no-arg cursor converter: " + type.getName(), ex);
         }
      }
   }
}
