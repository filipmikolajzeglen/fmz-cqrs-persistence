package com.filipmikolajzeglen.cqrs.persistence.database;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.filipmikolajzeglen.cqrs.core.Order.Direction;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Nulls;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.SingularAttribute;

/** The same ordered keys drive selection, SQL ordering and the exclusive continuation predicate. */
final class Keyset<E>
{
   private final List<Key> keys = new ArrayList<>();
   private final CursorToken token;

   private final boolean backwards;
   private final Map<ParameterExpression<Object>, Object> bindings = new LinkedHashMap<>();

   private record Key(String name, Path<?> path, boolean ascending, boolean nullable, ParameterExpression<Object> parameter) {}

   Keyset(CriteriaBuilder cb, Root<E> root, Map<String, Direction> sorting, String cursor)
   {
      List<SingularAttribute<?, ?>> attributes = new ArrayList<>();
      for (String name : sorting.keySet())
      {
         var attribute = root.getModel().getSingularAttribute(name);
         if (attribute.getPersistentAttributeType() != Attribute.PersistentAttributeType.BASIC)
         {
            throw new IllegalArgumentException("Expected a basic cursor attribute: " + name);
         }
         attributes.add(attribute);
      }
      if (attributes.stream().noneMatch(SingularAttribute::isId))
      {
         throw new IllegalArgumentException("Cursor pagination requires a unique identifier");
      }
      token = new CursorToken(root.getJavaType(), sorting, attributes);
      var position = cursor == null ? null : token.decode(cursor);
      backwards = position != null && position.backwards();
      for (int i = 0; i < attributes.size(); i++)
      {
         var attribute = attributes.get(i);
         String name = attribute.getName();
         var path = root.get(name);
         boolean nullable = attribute.isOptional() && !attribute.isId();
         boolean ascending = (sorting.get(name) == Direction.ASC) != backwards;
         ParameterExpression<Object> parameter = null;
         if (position != null)
         {
            Object value = position.values().get(i);
            if (value != null)
            {
               parameter = parameter(cb, path);
               bindings.put(parameter, value);
            }
            else if (!nullable)
            {
               throw new IllegalArgumentException("Null cursor key for a required attribute");
            }
         }
         keys.add(new Key(name, path, ascending, nullable, parameter));
      }
   }

   boolean backwards()
   {
      return backwards;
   }

   void bind(TypedQuery<?> query)
   {
      bindings.forEach(query::setParameter);
   }

   List<Path<?>> paths()
   {
      return keys.stream().map(Key::path).toList();
   }

   List<Order> orders(CriteriaBuilder cb)
   {
      return keys.stream().map(key -> key.ascending()
            ? cb.asc(key.path(), Nulls.LAST) : cb.desc(key.path(), Nulls.FIRST)).toList();
   }

   String previous(List<Object> values)
   {
      return token.encode(values, true);
   }

   String next(List<Object> values)
   {
      return token.encode(values, false);
   }

   /** Seek strictly in the requested direction, or check the opposite side including the boundary. */
   Predicate seek(CriteriaBuilder cb, Root<E> root, boolean opposite)
   {
      Predicate tail = null;
      for (int i = keys.size() - 1; i >= 0; i--)
      {
         Key key = keys.get(i);
         var path = root.get(key.name());
         boolean ascending = key.ascending() != opposite;
         Predicate later;
         Predicate equal;
         if (key.parameter() == null)
         {
            later = ascending ? cb.disjunction() : path.isNotNull();
            equal = path.isNull();
         }
         else
         {
            equal = cb.equal(path, key.parameter());
            later = compare(cb, path, key.parameter(), ascending);
            if (ascending && key.nullable())
            {
               later = cb.or(later, path.isNull());
            }
         }
         // Build the lexicographic condition from the last identifier to the first sort key.
         if (tail == null)
         {
            tail = opposite ? cb.or(later, equal) : later;
         }
         else
         {
            tail = cb.or(later, cb.and(equal, tail));
         }
      }
      return tail;
   }

   @SuppressWarnings("unchecked")
   private static ParameterExpression<Object> parameter(CriteriaBuilder cb, Path<?> path)
   {
      return cb.parameter((Class<Object>) path.getJavaType());
   }

   // A converted attribute can be sortable in SQL even if its domain type is not Comparable.
   @SuppressWarnings({"rawtypes", "unchecked"})
   private static Predicate compare(CriteriaBuilder cb, Path<?> path, Expression<?> value, boolean ascending)
   {
      Expression left = path;
      Expression right = value;
      return ascending ? cb.greaterThan(left, right) : cb.lessThan(left, right);
   }
}
