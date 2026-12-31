package com.filipmikolajzeglen.cqrs.persistence.database;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.filipmikolajzeglen.cqrs.core.Order.Direction;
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

   private record Key(Path<?> path, boolean ascending, boolean nullable) {}

   Keyset(Root<E> root, Map<String, Direction> sorting)
   {
      List<SingularAttribute<?, ?>> attributes = new ArrayList<>();
      sorting.forEach((name, direction) -> {
         var attribute = root.getModel().getSingularAttribute(name);
         if (attribute.getPersistentAttributeType() != Attribute.PersistentAttributeType.BASIC)
         {
            throw new IllegalArgumentException("Expected a basic cursor attribute: " + name);
         }
         attributes.add(attribute);
         keys.add(new Key(root.get(name), direction == Direction.ASC, attribute.isOptional() && !attribute.isId()));
      });
      if (attributes.stream().noneMatch(SingularAttribute::isId))
      {
         throw new IllegalArgumentException("Cursor pagination requires a unique identifier");
      }
      token = new CursorToken(root.getJavaType(), sorting, attributes);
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

   String encode(List<Object> values)
   {
      return token.encode(values);
   }

   Map<ParameterExpression<Object>, Object> seek(CriteriaBuilder cb, String after, List<Predicate> restrictions)
   {
      if (after == null)
      {
         return Map.of();
      }
      var values = token.decode(after);
      var bindings = new LinkedHashMap<ParameterExpression<Object>, Object>();
      Predicate tail = null;
      // Build k1 > v1 OR (k1 = v1 AND (k2 < v2 OR ...)) from the final identifier backwards.
      for (int i = keys.size() - 1; i >= 0; i--)
      {
         Key key = keys.get(i);
         var path = key.path();
         Object value = values.get(i);
         Predicate later;
         Predicate equal;
         if (value == null)
         {
            if (!key.nullable())
            {
               throw new IllegalArgumentException("Null cursor key for a required attribute");
            }
            later = key.ascending() ? cb.disjunction() : path.isNotNull();
            equal = path.isNull();
         }
         else
         {
            var parameter = parameter(cb, path);
            bindings.put(parameter, value);
            equal = cb.equal(path, parameter);
            later = compare(cb, key, parameter);
            if (key.ascending() && key.nullable())
            {
               later = cb.or(later, path.isNull());
            }
         }
         tail = tail == null ? later : cb.or(later, cb.and(equal, tail));
      }
      restrictions.add(tail);
      return bindings;
   }

   @SuppressWarnings("unchecked")
   private static ParameterExpression<Object> parameter(CriteriaBuilder cb, Path<?> path)
   {
      return cb.parameter((Class<Object>) path.getJavaType());
   }

   // A converted attribute can be sortable in SQL even if its domain type is not Comparable.
   @SuppressWarnings({"rawtypes", "unchecked"})
   private static Predicate compare(CriteriaBuilder cb, Key key, Expression<?> value)
   {
      Expression left = key.path();
      Expression right = value;
      return key.ascending() ? cb.greaterThan(left, right) : cb.lessThan(left, right);
   }
}
