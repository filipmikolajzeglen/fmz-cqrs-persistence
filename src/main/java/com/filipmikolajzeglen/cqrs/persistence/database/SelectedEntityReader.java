package com.filipmikolajzeglen.cqrs.persistence.database;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.metamodel.Attribute;

/**
 * Builds an unmanaged row from a narrow SELECT. Resolve access using the actual JPA mapping once per query.
 * Never mutate or merge an existing object from the persistence context.
 */
final class SelectedEntityReader<E> implements Function<Tuple, E>
{
   private final Constructor<E> constructor;
   private final List<Writer> writers;

   SelectedEntityReader(Class<E> type, List<String> properties, EntityManager entityManager)
   {
      try
      {
         constructor = type.getDeclaredConstructor();
         if (!constructor.trySetAccessible())
         {
            throw new IllegalArgumentException("Inaccessible no-arg constructor for " + type.getName());
         }
      }
      catch (NoSuchMethodException ex)
      {
         throw new IllegalArgumentException("Expected a no-arg constructor for " + type.getName(), ex);
      }
      var model = entityManager.getMetamodel().entity(type);
      writers = properties.stream().map(name -> writer(model.getAttribute(name))).toList();
   }

   @Override
   public E apply(Tuple tuple)
   {
      try
      {
         E row = constructor.newInstance();
         for (int i = 0; i < writers.size(); i++)
         {
            writers.get(i).set(row, tuple.get(i));
         }
         return row;
      }
      catch (ReflectiveOperationException ex)
      {
         throw new IllegalStateException("Cannot populate selected fields of " + constructor.getDeclaringClass().getName(), ex);
      }
   }

   private static Writer writer(Attribute<?, ?> attribute)
   {
      var member = attribute.getJavaMember();
      if (attribute.getPersistentAttributeType() != Attribute.PersistentAttributeType.BASIC)
      {
         throw new IllegalArgumentException("Expected a basic attribute: " + attribute.getName());
      }
      if (member instanceof Field field && field.trySetAccessible())
      {
         return field::set;
      }
      if (member instanceof Method getter)
      {
         String name = attribute.getName();
         String setterName = "set" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
         for (Class<?> type = getter.getDeclaringClass(); type != null; type = type.getSuperclass())
         {
            try
            {
               Method setter = type.getDeclaredMethod(setterName, getter.getReturnType());
               if (setter.trySetAccessible())
               {
                  return (target, value) -> setter.invoke(target, value);
               }
            }
            catch (NoSuchMethodException ignored)
            {
               // A mapped superclass may supply the setter.
            }
         }
      }
      throw new IllegalArgumentException("Cannot write selected attribute: " + member);
   }

   @FunctionalInterface
   private interface Writer
   {
      void set(Object target, Object value) throws ReflectiveOperationException;
   }
}
