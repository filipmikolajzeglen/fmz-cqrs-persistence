package com.filipmikolajzeglen.cqrs.persistence.database;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;

import com.filipmikolajzeglen.cqrs.core.Order;
import com.filipmikolajzeglen.cqrs.core.Query;
import com.filipmikolajzeglen.values.Input;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import lombok.Getter;

/**
 * Represents a database query with restrictions for a specific entity type.
 *
 * @param <ENTITY> the entity type
 */
@Getter
public class DatabaseQuery<ENTITY> extends Query<ENTITY> implements ConstrainingQuery<ENTITY>
{
   private final Class<ENTITY> entityType;

   private final List<Restriction<ENTITY>> restrictions;
   private final List<String> selectedProperties;
   private final List<Order> fallbackOrders;

   public DatabaseQuery(Class<ENTITY> entityType, List<Restriction<ENTITY>> restrictions)
   {
      this(entityType, restrictions, List.of(), List.of());
   }

   private DatabaseQuery(Class<ENTITY> entityType, List<Restriction<ENTITY>> restrictions,
         List<String> selectedProperties, List<Order> fallbackOrders)
   {
      this.entityType = Objects.requireNonNull(entityType);
      this.restrictions = List.copyOf(restrictions);
      this.selectedProperties = List.copyOf(selectedProperties);
      this.fallbackOrders = List.copyOf(fallbackOrders);
   }

   /**
    * Converts the query restrictions to an array of JPA predicates.
    *
    * @param cb   the criteria builder
    * @param root the root entity
    * @return an array of predicates
    */
   @Override
   public Predicate[] toRestrictions(CriteriaBuilder cb, Root<ENTITY> root)
   {
      return restrictions.stream()
            .map(r -> r.toPredicate(cb, root))
            .toArray(Predicate[]::new);
   }

   static List<String> validateProperties(List<String> properties)
   {
      if (properties.isEmpty() || properties.stream().anyMatch(String::isBlank)
            || new HashSet<>(properties).size() != properties.size())
      {
         throw new IllegalArgumentException("Select at least one distinct, non-blank attribute");
      }
      return List.copyOf(properties);
   }

   /** Select basic attributes by getter. End the selection with into(Dto.class) or asTuple(). */
   @SafeVarargs
   public final DatabaseProjectionQuery.Columns<ENTITY> select(PropertyBuilder.Getter<ENTITY, ?>... getters)
   {
      return new DatabaseProjectionQuery.Columns<>(this, Arrays.stream(getters)
            .map(PropertyBuilder::propertyNameFrom).toList());
   }

   /** Select mapped attribute names, in constructor order. */
   public DatabaseProjectionQuery.Columns<ENTITY> select(String... properties)
   {
      return new DatabaseProjectionQuery.Columns<>(this, List.of(properties));
   }

   /**
    * Creates a new builder for the given entity type.
    *
    * @param entityType the entity class
    * @param <ENTITY>   the entity type
    * @return a new builder
    */
   public static <ENTITY> Builder<ENTITY> builder(Class<ENTITY> entityType)
   {
      return new Builder<>(entityType);
   }

   @FunctionalInterface
   public interface OptionalSelection<ENTITY>
   {
      Builder<ENTITY> columns(Optional<? extends Collection<? extends PropertyBuilder.Getter<ENTITY, ?>>> columns);

      /** Omission and an empty collection keep the current selection. Explicit null is invalid. */
      default Builder<ENTITY> columns(Input<? extends Collection<? extends PropertyBuilder.Getter<ENTITY, ?>>> columns)
      {
         return columns(columns.isSupplied() ? Optional.of(columns.getNotNull()) : Optional.empty());
      }

      default Builder<ENTITY> columns(Collection<? extends PropertyBuilder.Getter<ENTITY, ?>> columns)
      {
         return columns(Optional.ofNullable(columns));
      }
   }

   /**
    * Builder for {@link DatabaseQuery}.
    *
    * @param <ENTITY> the entity type
    */
   public static final class Builder<ENTITY>
   {
      private final Class<ENTITY> entityType;
      private final List<Restriction<ENTITY>> restrictions = new ArrayList<>();
      private final List<Order> fallbackOrders = new ArrayList<>();
      private List<String> selectedProperties = List.of();

      public Builder(Class<ENTITY> entityType)
      {
         this.entityType = entityType;
      }

      /**
       * Starts building a restriction for a property using a property accessor.
       *
       * @param propertyAccessor the property accessor
       * @param <PROPERTY>       the property type
       * @return a property builder
       */
      public <PROPERTY> PropertyBuilder<ENTITY, PROPERTY> property(
            PropertyBuilder.Getter<ENTITY, PROPERTY> propertyAccessor)
      {
         return new PropertyBuilder<>(this, propertyAccessor);
      }

      /**
       * Starts building a restriction for a property using a property name.
       *
       * @param propertyAccessor the property name
       * @param <PROPERTY>       the property type
       * @return a property builder
       */
      public <PROPERTY> PropertyBuilder<ENTITY, PROPERTY> property(String propertyAccessor)
      {
         return new PropertyBuilder<>(this, propertyAccessor);
      }

      /**
       * Adds a custom restriction to the query.
       *
       * @param restrictionFn the restriction function
       * @return this builder
       */
      public Builder<ENTITY> withRestriction(BiFunction<CriteriaBuilder, Root<ENTITY>, Predicate> restrictionFn)
      {
         restrictions.add(restrictionFn::apply);
         return this;
      }

      /** Select the basic attributes to populate on an unmanaged read-only instance. */
      @SafeVarargs
      public final Builder<ENTITY> select(PropertyBuilder.Getter<ENTITY, ?>... getters)
      {
         return select(Arrays.asList(getters));
      }

      /** A required selection must contain at least one distinct getter. */
      public Builder<ENTITY> select(Collection<? extends PropertyBuilder.Getter<ENTITY, ?>> columns)
      {
         selectedProperties = validateProperties(columns.stream().map(PropertyBuilder::propertyNameFrom).toList());
         return this;
      }

      /** An absent or empty optional selection leaves the current selection unchanged. */
      public Builder<ENTITY> select(Optional<? extends Collection<? extends PropertyBuilder.Getter<ENTITY, ?>>> columns)
      {
         return columns.isEmpty() || columns.get().isEmpty() ? this : select(columns.get());
      }

      /** Only the following column selection is optional. */
      public OptionalSelection<ENTITY> optionally()
      {
         return this::select;
      }

      /** Replace the current selection. Explicitly empty selections are invalid. */
      public Builder<ENTITY> select(String... properties)
      {
         selectedProperties = validateProperties(List.of(properties));
         return this;
      }

      /** Restore the default managed-entity query. */
      public Builder<ENTITY> selectAll()
      {
         selectedProperties = List.of();
         return this;
      }

      /** Order by this property after any explicit strategy keys and before identifier tie-breakers. */
      public Builder<ENTITY> orderBy(String property, Order.Direction direction)
      {
         if (property.isBlank())
         {
            throw new IllegalArgumentException("Expected a non-blank sort property");
         }
         fallbackOrders.add(new Order(property, Objects.requireNonNull(direction)));
         return this;
      }

      public Builder<ENTITY> orderBy(PropertyBuilder.Getter<ENTITY, ?> getter, Order.Direction direction)
      {
         return orderBy(PropertyBuilder.propertyNameFrom(getter), direction);
      }

      /** Explicit spelling of the same fallback ordering as orderBy. */
      public Builder<ENTITY> withFallbackOrderBy(String property, Order.Direction direction)
      {
         return orderBy(property, direction);
      }

      public Builder<ENTITY> withFallbackOrderBy(PropertyBuilder.Getter<ENTITY, ?> getter, Order.Direction direction)
      {
         return orderBy(getter, direction);
      }

      /** Optionally construct a DTO directly using its constructor. */
      public <T> DatabaseProjectionQuery<ENTITY, T> into(Class<T> type)
      {
         return new DatabaseProjectionQuery.Columns<>(build(), selectedProperties).into(type);
      }

      public DatabaseProjectionQuery<ENTITY, Tuple> asTuple()
      {
         return new DatabaseProjectionQuery.Columns<>(build(), selectedProperties).asTuple();
      }

      /**
       * Builds the {@link DatabaseQuery} instance.
       *
       * @return the database query
       */
      public DatabaseQuery<ENTITY> build()
      {
         return new DatabaseQuery<>(entityType, restrictions, selectedProperties, fallbackOrders);
      }
   }
}
