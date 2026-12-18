---
inclusion: always
---

# Java & Spring Boot Coding Standards (OMS Project)

## 1. Architecture & Layering
- Strictly follow 3-tier architecture: `Controller -> Service -> Repository`.
- Never expose JPA `@Entity` classes directly in Controller requests or responses. Always use DTOs (prefer Java `record` for immutable request/response DTOs).
- Controllers must only handle HTTP routing, `@Valid` input validation, and HTTP status codes. All business logic belongs in `@Service`.

## 2. Dependency Injection & Lombok
- Always use Constructor Injection (via Lombok `@RequiredArgsConstructor`). Never use `@Autowired` field injection.
- Avoid `@Data` on JPA `@Entity` classes to prevent `equals`/`hashCode` and `toString` issues with lazy loading; use `@Getter`, `@Setter`, `@NoArgsConstructor`, `@AllArgsConstructor`, `@Builder`.

## 3. Error Handling & API Response
- Throw custom domain exceptions (e.g., `ResourceNotFoundException`, `InsufficientStockException`) in the Service layer.
- Handle all exceptions centrally via `@RestControllerAdvice` returning a unified error response or `ProblemDetail`.

## 4. Database & Transactions
- Annotate read-only service methods with `@Transactional(readOnly = true)` and write operations with `@Transactional`.
- Use `snake_case` for database table and column names.
