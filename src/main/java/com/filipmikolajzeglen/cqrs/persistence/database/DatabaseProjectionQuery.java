package com.filipmikolajzeglen.cqrs.persistence.database;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;

import com.filipmikolajzeglen.cqrs.core.Query;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.metamodel.Attribute;

/** A read-only query whose row type differs from the entity used for filtering and ordering. */
public final class DatabaseProjectionQuery<E, T> extends Query<T>
{
   private final DatabaseQuery<E> source;
   private final List<String> properties;
   private final Class<T> resultType;
   private final BiFunction<CriteriaBuilder, Selection<?>[], Selection<T>> constructor;

   private DatabaseProjectionQuery(Columns<E> columns, Class<T> resultType,
         BiFunction<CriteriaBuilder, Selection<?>[], Selection<T>> constructor)
   {
      this.source = columns.source;
      this.properties = columns.properties;
      this.resultType = resultType;
      this.constructor = constructor;
   }

   public DatabaseQuery<E> getSource()
   {
      return source;
   }

   public List<String> getProperties()
   {
      return properties;
   }

   public Class<T> getResultType()
   {
      return resultType;
   }

   Selection<T> select(CriteriaBuilder cb, Root<E> root)
   {
      Selection<?>[] selections = new Selection<?>[properties.size()];
      for (int i = 0; i < properties.size(); i++)
      {
         String property = properties.get(i);
         var attribute = root.getModel().getAttribute(property);
         if (attribute.getPersistentAttributeType() != Attribute.PersistentAttributeType.BASIC)
         {
            throw new IllegalArgumentException("Expected a basic attribute: " + property);
         }
         selections[i] = root.get(property).alias(property);
      }
      return constructor.apply(cb, selections);
   }

   /** Immutable selection for the optional DTO and Tuple APIs. */
   public static final class Columns<E>
   {
      private final DatabaseQuery<E> source;
      private final List<String> properties;

      Columns(DatabaseQuery<E> source, List<String> properties)
      {
         this.source = source;
         this.properties = DatabaseQuery.validateProperties(properties);
      }

      /** Match a DTO or record constructor by column order and Java types. */
      public <T> DatabaseProjectionQuery<E, T> into(Class<T> type)
      {
         Objects.requireNonNull(type, "type");
         if (type == source.getEntityType() || type.isAnnotationPresent(jakarta.persistence.Entity.class))
         {
            throw new IllegalArgumentException("Use a DTO or record instead of an entity");
         }
         return new DatabaseProjectionQuery<>(this, type, (cb, selections) -> cb.construct(type, selections));
      }

      /** Tuple aliases are the mapped Java attribute names. */
      public DatabaseProjectionQuery<E, Tuple> asTuple()
      {
         return new DatabaseProjectionQuery<>(this, Tuple.class, CriteriaBuilder::tuple);
      }
   }
}
