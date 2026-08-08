# `@ElementCollection` in JPA/Hibernate

## What it is

`@ElementCollection` maps a collection of **basic values** (strings, numbers, enums, embeddables)
that belong to an entity but aren't entities themselves. The values are stored in a separate
table, but that table has no identity or lifecycle of its own — it only exists as long as the
owning entity does.

Example from `User.java`:

```java
@ElementCollection(fetch = FetchType.EAGER)
@CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
@Column(name = "role")
@Enumerated(EnumType.STRING)
private Set<Role> roles = new HashSet<>();
```

This creates a `user_roles` table:

| user_id (FK) | role  |
|---|---|
| abc-123 | ADMIN |
| abc-123 | USER |

- `@CollectionTable` names the table and the foreign key column back to the owner.
- `@Column` names the column that holds the actual value (here, `role`).
- `@Enumerated(EnumType.STRING)` is only needed because `Role` is an enum — it tells Hibernate
  to store `"ADMIN"` instead of the ordinal `0`.

## Why use it (vs. alternatives)

- **vs. a comma-joined string column** (`"ADMIN,USER"`): keeps the data queryable and properly
  typed instead of a string you have to parse/split in application code.
- **vs. a full `@OneToMany` entity**: `Role` isn't a thing with its own identity, audit
  timestamps, or behavior — it's just a value. Making it a full `@Entity` with `@OneToMany` would
  mean an unnecessary primary key and a repository for something that's conceptually just
  "a set of labels this user has."
- `@ElementCollection` is the right middle ground: relational storage without entity overhead.

## When to use it

Use `@ElementCollection` when:
- The collection holds simple values or embeddables (not things you'd ever look up
  independently, like `Order` or `Payment`).
- The values have **no lifecycle of their own** — they're created and deleted only as part of
  the owning entity (Hibernate manages the join table automatically: add to the `Set`/`List`,
  it's inserted; remove, it's deleted).
- You don't need to query the collection's rows directly from a repository — you always access
  them through the owning entity.

Don't use it when the items need their own identity, need to be referenced from elsewhere, or
have their own fields beyond a single value — that's when a real `@OneToMany` relationship to
another `@Entity` is the correct choice.

## Fetch type: `EAGER` vs `LAZY`

Hibernate's default for `@ElementCollection` is `FetchType.LAZY` — the collection is only loaded
when accessed, requiring an open Hibernate session at that point.

In `User.java`, `roles` is set to `FetchType.EAGER` instead, because:
- The collection is small (a handful of enum values per user).
- `roles` is needed almost every time a `User` is loaded — e.g. for authorization checks right
  after fetching the user — so lazy-loading would just mean triggering the fetch anyway,
  immediately, on nearly every code path.

For larger or rarely-needed collections, `LAZY` (the default) is usually the better choice to
avoid pulling in data that most callers don't need.
