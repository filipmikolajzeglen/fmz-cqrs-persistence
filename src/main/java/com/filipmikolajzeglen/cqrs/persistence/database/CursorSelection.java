package com.filipmikolajzeglen.cqrs.persistence.database;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import jakarta.persistence.Tuple;
import jakarta.persistence.TupleElement;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Selection;

/** Fetch missing sort keys alongside the public selection. Keep the extra columns private. */
final class CursorSelection<T>
{
   private final Class<T> type;
   private final List<Selection<?>> columns = new ArrayList<>();
   private final int visible;
   private final int[] indexes;

   CursorSelection(Selection<T> selection, Class<T> type, List<Path<?>> keys)
   {
      this.type = type;
      if (type == Tuple.class)
      {
         columns.addAll(selection.getCompoundSelectionItems());
      }
      else
      {
         columns.add(selection);
      }
      visible = columns.size();
      indexes = keys.stream().mapToInt(this::index).toArray();
   }

   private int index(Path<?> key)
   {
      for (int i = 0; i < columns.size(); i++)
      {
         if (columns.get(i) instanceof Path<?> path && path.getModel().equals(key.getModel()))
         {
            return i;
         }
      }
      columns.add(key);
      return columns.size() - 1;
   }

   int addHidden(Selection<?> selection)
   {
      columns.add(selection);
      return columns.size() - 1;
   }

   Selection<?>[] columns()
   {
      return columns.toArray(Selection<?>[]::new);
   }

   List<Object> keys(Tuple row)
   {
      return Arrays.stream(indexes).mapToObj(row::get).toList();
   }

   T read(Tuple row)
   {
      if (type != Tuple.class)
      {
         return type.cast(row.get(0));
      }
      return type.cast(visible == columns.size() ? row : new VisibleTuple(row, visible));
   }

   private record VisibleTuple(Tuple row, int size) implements Tuple
   {
      @Override public Object get(int index) { return row.get(check(index)); }
      @Override public <X> X get(int index, Class<X> type) { return row.get(check(index), type); }
      @Override public Object get(String alias) { return get(indexOf(alias)); }
      @Override public <X> X get(String alias, Class<X> type) { return get(indexOf(alias), type); }
      @Override public Object[] toArray() { return Arrays.copyOf(row.toArray(), size); }
      @Override public List<TupleElement<?>> getElements() { return List.copyOf(row.getElements().subList(0, size)); }

      @Override
      public <X> X get(TupleElement<X> element)
      {
         check(getElements().indexOf(element));
         return row.get(element);
      }

      private int check(int index)
      {
         if (index < 0 || index >= size)
         {
            throw new IllegalArgumentException("Unselected tuple element");
         }
         return index;
      }

      private int indexOf(String alias)
      {
         for (int i = 0; i < size; i++)
         {
            if (alias != null && alias.equals(row.getElements().get(i).getAlias()))
            {
               return i;
            }
         }
         throw new IllegalArgumentException("Unselected tuple alias: " + alias);
      }
   }
}
