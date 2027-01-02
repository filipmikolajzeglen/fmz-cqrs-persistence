package com.filipmikolajzeglen.cqrs.persistence.database;

import java.beans.Introspector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;

import com.filipmikolajzeglen.values.Input;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.perfectable.introspection.FunctionalReference;

/**
 * Builder for adding property-based restrictions to a {@link DatabaseQuery}.
 * Range operators require a non-null Comparable bound. With {@code optionally()},
 * an omitted Input, an empty Optional or a nullable value without a bound skips the filter.
 * A supplied Input containing null is invalid for ranges. Use {@link #isNull()} to match SQL NULL.
 *
 * @param <ENTITY>   the entity type
 * @param <PROPERTY> the property type
 */
public class PropertyBuilder<ENTITY, PROPERTY>
{
   /**
    * The parent query builder.
    */
   private final DatabaseQuery.Builder<ENTITY> parent;

   /**
    * Strategy for resolving the initial property path.
    */
   private final AccessorStrategy<ENTITY> accessorStrategy;

   /**
    * Strategy for negating restrictions.
    */
   private final NegationStrategy negationStrategy;

   /**
    * List of strategies for resolving nested property paths (for then() chaining).
    */
   private final List<PathStepStrategy> pathStepStrategies;

   /**
    * Creates a property builder for a given property accessor.
    *
    * @param parent   the parent query builder
    * @param accessor the property accessor
    */
   public PropertyBuilder(DatabaseQuery.Builder<ENTITY> parent, Getter<ENTITY, PROPERTY> accessor)
   {
      this(parent, AccessorStrategy.byGetter(accessor), NegationStrategy.INITIAL,
            List.of(PathStepStrategy.getter(accessor)));
   }

   /**
    * Creates a property builder for a given property name.
    *
    * @param parent      the parent query builder
    * @param rawAccessor the property name
    */
   public PropertyBuilder(DatabaseQuery.Builder<ENTITY> parent, String rawAccessor)
   {
      this(parent, AccessorStrategy.byName(rawAccessor), NegationStrategy.INITIAL,
            List.of(PathStepStrategy.name(rawAccessor)));
   }

   /**
    * Internal constructor for advanced usage with path steps.
    */
   private PropertyBuilder(DatabaseQuery.Builder<ENTITY> parent,
         AccessorStrategy<ENTITY> accessorStrategy, NegationStrategy negationStrategy,
         List<PathStepStrategy> pathStepStrategies)
   {
      this.parent = parent;
      this.accessorStrategy = accessorStrategy;
      this.negationStrategy = negationStrategy;
      this.pathStepStrategies = pathStepStrategies;
   }

   /**
    * Negates the next restriction.
    *
    * @return a new property builder with negation applied
    */
   public PropertyBuilder<ENTITY, PROPERTY> not()
   {
      return new PropertyBuilder<>(parent, accessorStrategy, negationStrategy.negate(), pathStepStrategies);
   }

   /** Make just the next comparison optional, preserving the current path and negation. */
   public OptionalProperty optionally()
   {
      return new OptionalProperty();
   }

   public final class OptionalProperty
   {
      private OptionalProperty() {}

      /** Omission skips this filter. A supplied null matches SQL NULL. */
      public DatabaseQuery.Builder<ENTITY> equalTo(Input<? extends PROPERTY> value)
      {
         if (!value.isSupplied())
         {
            return parent;
         }
         return value.get() == null ? isNull() : PropertyBuilder.this.equalTo(value.get());
      }

      public DatabaseQuery.Builder<ENTITY> equalTo(PROPERTY value)
      {
         return equalToIfPresent(Optional.ofNullable(value));
      }

      public DatabaseQuery.Builder<ENTITY> equalTo(Optional<? extends PROPERTY> value)
      {
         return equalToIfPresent(value);
      }

      public DatabaseQuery.Builder<ENTITY> lessThan(Input<? extends PROPERTY> value)
      {
         return compareIfSupplied(value, Comparison.LT);
      }

      public DatabaseQuery.Builder<ENTITY> lessThan(Optional<? extends PROPERTY> value)
      {
         return lessThan(value.orElse(null));
      }

      public DatabaseQuery.Builder<ENTITY> lessThan(PROPERTY value)
      {
         return value == null ? parent : PropertyBuilder.this.lessThan(value);
      }

      public DatabaseQuery.Builder<ENTITY> lessThanOrEqualTo(Input<? extends PROPERTY> value)
      {
         return compareIfSupplied(value, Comparison.LE);
      }

      public DatabaseQuery.Builder<ENTITY> lessThanOrEqualTo(Optional<? extends PROPERTY> value)
      {
         return lessThanOrEqualTo(value.orElse(null));
      }

      public DatabaseQuery.Builder<ENTITY> lessThanOrEqualTo(PROPERTY value)
      {
         return value == null ? parent : PropertyBuilder.this.lessThanOrEqualTo(value);
      }

      public DatabaseQuery.Builder<ENTITY> greaterThan(Input<? extends PROPERTY> value)
      {
         return compareIfSupplied(value, Comparison.GT);
      }

      public DatabaseQuery.Builder<ENTITY> greaterThan(Optional<? extends PROPERTY> value)
      {
         return greaterThan(value.orElse(null));
      }

      public DatabaseQuery.Builder<ENTITY> greaterThan(PROPERTY value)
      {
         return value == null ? parent : PropertyBuilder.this.greaterThan(value);
      }

      public DatabaseQuery.Builder<ENTITY> greaterThanOrEqualTo(Input<? extends PROPERTY> value)
      {
         return compareIfSupplied(value, Comparison.GE);
      }

      public DatabaseQuery.Builder<ENTITY> greaterThanOrEqualTo(Optional<? extends PROPERTY> value)
      {
         return greaterThanOrEqualTo(value.orElse(null));
      }

      public DatabaseQuery.Builder<ENTITY> greaterThanOrEqualTo(PROPERTY value)
      {
         return value == null ? parent : PropertyBuilder.this.greaterThanOrEqualTo(value);
      }

      private DatabaseQuery.Builder<ENTITY> compareIfSupplied(Input<? extends PROPERTY> value, Comparison comparison)
      {
         return value.isSupplied() ? compare(value.getNotNull(), comparison) : parent;
      }

      /** An omitted input skips the filter. A supplied empty collection matches no rows. */
      public DatabaseQuery.Builder<ENTITY> in(Input<? extends Collection<? extends PROPERTY>> values)
      {
         return values.isSupplied() ? PropertyBuilder.this.in(values.getNotNull()) : parent;
      }

      public DatabaseQuery.Builder<ENTITY> in(Collection<PROPERTY> values)
      {
         return inIfPresent(Optional.ofNullable(values));
      }

      public DatabaseQuery.Builder<ENTITY> in(Optional<? extends Collection<PROPERTY>> values)
      {
         return inIfPresent(values);
      }
   }

   /**
    * Adds an equality restriction for the property.
    *
    * @param property the value to compare
    * @return the parent builder
    */
   public DatabaseQuery.Builder<ENTITY> equalTo(PROPERTY property)
   {
      return addRestriction((criteriaBuilder, root) -> {
         Path<?> path = resolvePath(root);
         return criteriaBuilder.equal(path, property);
      });
   }

   /**
    * Adds an equality restriction for the property using Optional.
    *
    * @param propertyOpt the optional value to compare
    * @return the parent builder
    */
   @SuppressWarnings({ "OptionalUsedAsFieldOrParameterType" })
   public DatabaseQuery.Builder<ENTITY> equalTo(Optional<PROPERTY> propertyOpt)
   {
      return equalToIfPresent(propertyOpt);
   }

   /** An empty Optional omits the filter. */
   public DatabaseQuery.Builder<ENTITY> equalToIfPresent(Optional<? extends PROPERTY> value)
   {
      return value.isEmpty() ? parent : equalTo(value.get());
   }

   public DatabaseQuery.Builder<ENTITY> lessThan(PROPERTY value)
   {
      return compare(value, Comparison.LT);
   }

   public DatabaseQuery.Builder<ENTITY> lessThanOrEqualTo(PROPERTY value)
   {
      return compare(value, Comparison.LE);
   }

   public DatabaseQuery.Builder<ENTITY> greaterThan(PROPERTY value)
   {
      return compare(value, Comparison.GT);
   }

   public DatabaseQuery.Builder<ENTITY> greaterThanOrEqualTo(PROPERTY value)
   {
      return compare(value, Comparison.GE);
   }

   private DatabaseQuery.Builder<ENTITY> compare(PROPERTY value, Comparison comparison)
   {
      if (!(Objects.requireNonNull(value, "Expected a comparison bound") instanceof Comparable<?> bound))
      {
         throw new IllegalArgumentException("Expected a Comparable bound for " + comparison);
      }
      return addRestriction((cb, root) -> comparison.test(cb, resolvePath(root), bound));
   }

   private enum Comparison
   {
      LT, LE, GT, GE;

      // Path resolution also supports untyped names. Keep the unchecked JPA bridge local
      // and use the domain value directly so the mapped attribute converter still applies.
      @SuppressWarnings({"rawtypes", "unchecked"})
      Predicate test(CriteriaBuilder cb, Path path, Comparable bound)
      {
         return switch (this)
         {
            case LT -> cb.lessThan(path, bound);
            case LE -> cb.lessThanOrEqualTo(path, bound);
            case GT -> cb.greaterThan(path, bound);
            case GE -> cb.greaterThanOrEqualTo(path, bound);
         };
      }
   }

   /**
    * Adds a restriction that the property is null.
    *
    * @return the parent builder
    */
   public DatabaseQuery.Builder<ENTITY> isNull()
   {
      return addRestriction((criteriaBuilder, root) -> {
         Path<?> path = resolvePath(root);
         return criteriaBuilder.isNull(path);
      });
   }

   /**
    * Adds a restriction that the property is not null.
    *
    * @return the parent builder
    */
   public DatabaseQuery.Builder<ENTITY> isNotNull()
   {
      return addRestriction((criteriaBuilder, root) -> {
         Path<?> path = resolvePath(root);
         return criteriaBuilder.isNotNull(path);
      });
   }

   /** An empty set matches no rows. A null element selects SQL NULL. */
   public DatabaseQuery.Builder<ENTITY> in(Collection<? extends PROPERTY> properties)
   {
      List<? extends PROPERTY> values = properties.stream().filter(Objects::nonNull).toList();
      boolean includesNull = values.size() != properties.size();
      return addRestriction((cb, root) -> {
         Path<?> path = resolvePath(root);
         if (values.isEmpty())
         {
            return includesNull ? cb.isNull(path) : cb.disjunction();
         }
         Predicate predicate = path.in(values);
         return includesNull ? cb.or(predicate, cb.isNull(path)) : predicate;
      });
   }

   public DatabaseQuery.Builder<ENTITY> in(Optional<? extends Collection<PROPERTY>> properties)
   {
      return inIfPresent(properties);
   }

   /** Only an absent selection omits the filter. */
   public DatabaseQuery.Builder<ENTITY> inIfPresent(Optional<? extends Collection<PROPERTY>> properties)
   {
      return properties.isEmpty() ? parent : in(properties.get());
   }

   private DatabaseQuery.Builder<ENTITY> addRestriction(
         BiFunction<CriteriaBuilder, Root<ENTITY>, Predicate> predicateFn)
   {
      parent.withRestriction((criteriaBuilder, root) -> {
         Predicate rawPredicate = predicateFn.apply(criteriaBuilder, root);
         return negationStrategy.apply(criteriaBuilder, rawPredicate);
      });

      return parent;
   }

   /**
    * Functional interface for property getter references.
    *
    * @param <E> the entity type
    * @param <V> the property type
    */
   @FunctionalInterface
   public interface Getter<E, V> extends FunctionalReference
   {
      V get(E entity);
   }

   static String propertyNameFrom(Getter<?, ?> getter)
   {
      String name = getter.introspect().referencedMethod().getName();
      return Introspector.decapitalize(name.replaceFirst("^(get|is)(?=[A-Z])", ""));
   }

   /**
    * Functional interface for property setter references.
    *
    * @param <E> the entity type
    * @param <V> the property type
    */
   @FunctionalInterface
   public interface Setter<E, V> extends FunctionalReference
   {
      void set(E entity, V value);
   }

   /**
    * Functional interface for restriction with value.
    *
    * @param <ENTITY> the entity type
    * @param <T>      the value type
    */
   @FunctionalInterface
   private interface RestrictionFunction<ENTITY, T>
   {
      Predicate apply(CriteriaBuilder cb, Root<ENTITY> root, T value);
   }

   /**
    * Strategy for resolving property access.
    */
   sealed interface AccessorStrategy<ENTITY>
   {
      /**
       * Resolves the property path from the root entity.
       *
       * @param root the root entity
       * @return the property path
       */
      Path<?> resolve(Root<ENTITY> root);

      /**
       * Creates an accessor strategy using a property getter.
       *
       * @param getter the property getter
       * @return the accessor strategy
       */
      static <ENTITY, PROPERTY> AccessorStrategy<ENTITY> byGetter(PropertyBuilder.Getter<ENTITY, PROPERTY> getter)
      {
         return new GetterAccessor<>(getter);
      }

      /**
       * Creates an accessor strategy using a property name.
       *
       * @param propertyName the property name
       * @return the accessor strategy
       */
      static <ENTITY> AccessorStrategy<ENTITY> byName(String propertyName)
      {
         return new RawAccessor<>(propertyName);
      }

      /**
       * Accessor strategy using a property getter.
       */
      final class GetterAccessor<ENTITY, PROPERTY> implements AccessorStrategy<ENTITY>
      {
         private final PropertyBuilder.Getter<ENTITY, PROPERTY> getter;

         public GetterAccessor(PropertyBuilder.Getter<ENTITY, PROPERTY> getter)
         {
            this.getter = getter;
         }

         @Override
         public Path<?> resolve(Root<ENTITY> root)
         {
            String propertyName = propertyNameFrom(getter);
            return root.get(propertyName);
         }
      }

      /**
       * Accessor strategy using a property name.
       */
      final class RawAccessor<ENTITY> implements AccessorStrategy<ENTITY>
      {
         private final String path;

         public RawAccessor(String path)
         {
            this.path = path;
         }

         @Override
         public Path<?> resolve(Root<ENTITY> root)
         {
            return root.get(path);
         }
      }
   }

   /**
    * Strategy for negating restrictions.
    */
   sealed interface NegationStrategy
   {
      /**
       * The initial (non-negated) strategy.
       */
      NegationStrategy INITIAL = ForwardStrategy.INSTANCE;

      /**
       * Applies negation to the given predicate if needed.
       *
       * @param cb        the criteria builder
       * @param predicate the predicate to possibly negate
       * @return the (possibly negated) predicate
       */
      Predicate apply(CriteriaBuilder cb, Predicate predicate);

      /**
       * Returns the opposite negation strategy.
       *
       * @return the negated or non-negated strategy
       */
      NegationStrategy negate();

      /**
       * Negated strategy implementation.
       */
      final class NegatedStrategy implements NegationStrategy
      {
         static final NegationStrategy INSTANCE = new NegatedStrategy();

         @Override
         public Predicate apply(CriteriaBuilder cb, Predicate predicate)
         {
            return cb.not(predicate);
         }

         @SuppressWarnings("ClassEscapesDefinedScope")
         @Override
         public NegationStrategy negate()
         {
            return ForwardStrategy.INSTANCE;
         }
      }

      /**
       * Forward (non-negated) strategy implementation.
       */
      final class ForwardStrategy implements NegationStrategy
      {
         static final NegationStrategy INSTANCE = new ForwardStrategy();

         @Override
         public Predicate apply(CriteriaBuilder cb, Predicate predicate)
         {
            return predicate;
         }

         @SuppressWarnings("ClassEscapesDefinedScope")
         @Override
         public NegationStrategy negate()
         {
            return NegatedStrategy.INSTANCE;
         }
      }
   }

   /**
    * Adds a nested property step using a getter reference.
    *
    * @param getter the getter for the next property in the path
    * @return a new property builder for the nested property
    */
   public <NEXT> PropertyBuilder<ENTITY, NEXT> then(Getter<PROPERTY, NEXT> getter)
   {
      List<PathStepStrategy> newSteps = new ArrayList<>(this.pathStepStrategies);
      newSteps.add(PathStepStrategy.getter(getter));
      return new PropertyBuilder<>(parent, accessorStrategy, negationStrategy, newSteps);
   }

   /**
    * Adds a nested property step using a property name.
    *
    * @param propertyName the name of the next property in the path
    * @return a new property builder for the nested property
    */
   public PropertyBuilder<ENTITY, Object> then(String propertyName)
   {
      List<PathStepStrategy> newSteps = new ArrayList<>(this.pathStepStrategies);
      newSteps.add(PathStepStrategy.name(propertyName));
      return new PropertyBuilder<>(parent, accessorStrategy, negationStrategy, newSteps);
   }

   /**
    * Resolves the full property path, including all nested steps.
    *
    * @param root the root entity
    * @return the resolved property path
    */
   private Path<?> resolvePath(Root<ENTITY> root)
   {
      Path<?> path = accessorStrategy.resolve(root);
      if (!pathStepStrategies.isEmpty())
      {
         for (int i = 1; i < pathStepStrategies.size(); i++)
         {
            path = pathStepStrategies.get(i).apply(path);
         }
      }
      return path;
   }

   /**
    * Strategy for resolving a step in a nested property path.
    */
   private sealed interface PathStepStrategy
   {
      /**
       * Applies this step to the given path.
       *
       * @param from the current path
       * @return the next path
       */
      Path<?> apply(Path<?> from);

      /**
       * Creates a step using a getter reference.
       *
       * @param getter the getter
       * @return the path step strategy
       */
      static PathStepStrategy getter(Getter<?, ?> getter) {
         return new GetterPathStepStrategy(getter);
      }

      /**
       * Creates a step using a property name.
       *
       * @param propertyName the property name
       * @return the path step strategy
       */
      static PathStepStrategy name(String propertyName) {
         return new NamePathStepStrategy(propertyName);
      }

      final class GetterPathStepStrategy implements PathStepStrategy
      {
         private final Getter<?, ?> getter;

         GetterPathStepStrategy(Getter<?, ?> getter)
         {
            this.getter = getter;
         }

         @Override
         public Path<?> apply(Path<?> from)
         {
            String propertyName = propertyNameFrom(getter);
            return from.get(propertyName);
         }
      }

      final class NamePathStepStrategy implements PathStepStrategy
      {
         private final String propertyName;

         NamePathStepStrategy(String propertyName)
         {
            this.propertyName = propertyName;
         }

         @Override
         public Path<?> apply(Path<?> from)
         {
            return from.get(propertyName);
         }
      }
   }
}
