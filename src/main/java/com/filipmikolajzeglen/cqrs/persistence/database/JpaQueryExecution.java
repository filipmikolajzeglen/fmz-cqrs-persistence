package com.filipmikolajzeglen.cqrs.persistence.database;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeSet;
import java.util.function.BiFunction;

import com.filipmikolajzeglen.cqrs.core.Order.Direction;
import com.filipmikolajzeglen.cqrs.core.OrderedResultStrategy;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import com.filipmikolajzeglen.cqrs.core.ResultStrategyVisitor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.metamodel.SingularAttribute;
import lombok.RequiredArgsConstructor;

/** One execution per dispatch. Entity E owns the restrictions, T is the selected row, R is the strategy result. */
@RequiredArgsConstructor
final class JpaQueryExecution<E, T, R> implements ResultStrategyVisitor<T, R, R>
{
   private final EntityManager entityManager;
   private final DatabaseQuery<E> source;
   private final Class<T> resultType;
   private final BiFunction<CriteriaBuilder, Root<E>, Selection<T>> selection;

   R execute(ResultStrategy<T, R> strategy)
   {
      return strategy.accept(this, null);
   }

   private TypedQuery<T> rows(ResultStrategy<T, R> resultStrategy)
   {
      CriteriaBuilder criteriaBuilder = entityManager.getCriteriaBuilder();
      CriteriaQuery<T> criteriaQuery = criteriaBuilder.createQuery(resultType);
      Root<E> root = criteriaQuery.from(source.getEntityType());
      criteriaQuery.select(selection.apply(criteriaBuilder, root)).where(source.toRestrictions(criteriaBuilder, root));

      List<Order> orders = new ArrayList<>();
      var identifiers = new TreeSet<String>();
      root.getModel().getSingularAttributes().stream()
            .filter(SingularAttribute::isId)
            .map(SingularAttribute::getName)
            .forEach(identifiers::add);
      // Client sort keys take priority. Append missing fallback keys even when the client supplied a sort.
      var sorting = new LinkedHashMap<String, Direction>();
      if (resultStrategy instanceof OrderedResultStrategy<?, ?> sortable)
      {
         sortable.getOrders().forEach(order -> sorting.putIfAbsent(order.getProperty(), order.getDirection()));
      }
      source.getFallbackOrders().forEach(order -> sorting.putIfAbsent(order.getProperty(), order.getDirection()));
      sorting.forEach((property, direction) -> {
         var path = root.get(property);
         orders.add(direction == Direction.ASC
               ? criteriaBuilder.asc(path) : criteriaBuilder.desc(path));
         identifiers.remove(property);
      });
      // A stable tie-breaker keeps rows from moving between pages with equal sort keys.
      identifiers.forEach(id -> orders.add(criteriaBuilder.asc(root.get(id))));
      criteriaQuery.orderBy(orders);
      return entityManager.createQuery(criteriaQuery);
   }

   private long count()
   {
      CriteriaBuilder cb = entityManager.getCriteriaBuilder();
      CriteriaQuery<Long> criteria = cb.createQuery(Long.class);
      Root<E> root = criteria.from(source.getEntityType());
      criteria.select(cb.count(root)).where(source.toRestrictions(cb, root));
      return entityManager.createQuery(criteria).getSingleResult();
   }

   @Override
   public R visitSingle(ResultStrategy<T, R> strategy, R ignored)
   {
      // A second row is enough to detect ambiguity.
      return strategy.expand(rows(strategy).setMaxResults(2).getResultList());
   }

   @Override
   public R visitOptional(ResultStrategy<T, R> strategy, R ignored)
   {
      return visitSingle(strategy, ignored);
   }

   @Override
   public R visitFirst(ResultStrategy<T, R> strategy, R ignored)
   {
      return strategy.expand(rows(strategy).setMaxResults(1).getResultList());
   }

   @Override
   public R visitList(ResultStrategy<T, R> strategy, R ignored)
   {
      TypedQuery<T> query = rows(strategy);
      try
      {
         int offset = strategy.getOffset();
         int limit = strategy.getLimit();
         query.setFirstResult(offset).setMaxResults(limit);
      }
      catch (UnsupportedOperationException unbounded)
      {
         // The default list strategy supplies no window.
      }
      return strategy.expand(query.getResultList());
   }

   @Override
   @SuppressWarnings("unchecked")
   public R visitExist(ResultStrategy<T, R> strategy, R ignored)
   {
      CriteriaBuilder cb = entityManager.getCriteriaBuilder();
      CriteriaQuery<Integer> criteria = cb.createQuery(Integer.class);
      Root<E> root = criteria.from(source.getEntityType());
      criteria.select(cb.literal(1)).where(source.toRestrictions(cb, root));
      return (R) Boolean.valueOf(!entityManager.createQuery(criteria).setMaxResults(1).getResultList().isEmpty());
   }

   @Override
   @SuppressWarnings("unchecked")
   public R visitCount(ResultStrategy<T, R> strategy, R ignored)
   {
      return (R) Long.valueOf(count());
   }

   @Override
   public R visitPaged(ResultStrategy<T, R> strategy, R ignored)
   {
      int page = strategy.getPage();
      int size = strategy.getSize();
      List<T> content = rows(strategy).setFirstResult(Math.multiplyExact(page, size)).setMaxResults(size).getResultList();
      return strategy.expandPage(content, count());
   }

   @Override
   public R visitSliced(ResultStrategy<T, R> strategy, R ignored)
   {
      int offset = strategy.getOffset();
      int limit = strategy.getLimit();
      List<T> results = rows(strategy).setFirstResult(offset).setMaxResults(Math.addExact(limit, 1)).getResultList();
      boolean hasNext = results.size() > limit;
      return strategy.expandSlice(hasNext ? results.subList(0, limit) : results, hasNext);
   }
}
