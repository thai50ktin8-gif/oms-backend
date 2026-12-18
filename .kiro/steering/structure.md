# OMS Backend - Project Structure

## Directory Layout
```
src/
├── main/
│   ├── java/com/rikkei/oms/
│   │   ├── controller/          # REST endpoints (@RestController)
│   │   ├── service/             # Business logic (@Service)
│   │   ├── entity/              # JPA entities (@Entity)
│   │   ├── repository/          # Data access (extends JpaRepository)
│   │   ├── dto/                 # Data Transfer Objects (request/response)
│   │   ├── exception/           # Custom exceptions
│   │   └── OmsBackendApplication.java  # Spring Boot entry point
│   └── resources/
│       └── application.yml      # Configuration
└── test/java/com/rikkei/oms/   # Test files
```

## Package Organization

### Controllers
- Located in `controller/` package
- Annotated with `@RestController`
- Base path: `/api/v1/`
- Each domain (Customer, Product) has its own controller
- Use dependency injection via `@RequiredArgsConstructor` (Lombok)

### Services
- Located in `service/` package
- Annotated with `@Service`
- Contains business logic and validation
- Throws `ResponseStatusException` for error handling
- Returns DTOs from service methods

### Entities
- Located in `entity/` package
- Annotated with `@Entity` and `@Table`
- Uses Lombok annotations: `@Getter`, `@Setter`, `@NoArgsConstructor`, `@AllArgsConstructor`, `@Builder`
- Primary key: `@Id @GeneratedValue(strategy = GenerationType.IDENTITY)`

### DTOs
- Located in `dto/` package
- Request objects: `*Request` (e.g., `CustomerRequest`)
- Response objects: `*Response` (e.g., `CustomerResponse`)
- Typically Java Records for immutability

### Repositories
- Located in `repository/` package
- Extend `JpaRepository<Entity, ID>`
- Custom query methods for specific business queries

### Exceptions
- Located in `exception/` package
- Custom exception handling if needed
- Currently uses Spring's `ResponseStatusException`

## Configuration Files
- `pom.xml` - Maven configuration and dependencies
- `docker-compose.yml` - PostgreSQL setup for local development
- `application.yml` - Spring Boot application properties

## Naming Conventions
- Classes: PascalCase (e.g., `CustomerController`, `CustomerService`)
- Methods: camelCase
- Constants: UPPER_SNAKE_CASE
- API endpoints: kebab-case (e.g., `/api/v1/customers`)
- Database tables: snake_case (e.g., `customers`)
