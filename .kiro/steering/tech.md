# OMS Backend - Technology Stack

## Build System
- **Build Tool**: Maven (pom.xml)
- **Java Version**: Java 21
- **Spring Boot Version**: 3.4.1

## Core Stack
- **Framework**: Spring Boot 3.4.1
- **REST API**: Spring Web (embedded Tomcat)
- **ORM**: Spring Data JPA with Hibernate
- **Database**: PostgreSQL 16
- **Validation**: Spring Validation (Jakarta validation annotations)
- **Utilities**: Lombok (reduces boilerplate with annotations)

## Testing
- JUnit 5
- Mockito
- Spring Boot Test

## Common Commands

### Build
```bash
mvn clean package
```

### Run Application
```bash
mvn spring-boot:run
```

### Run Tests
```bash
mvn test
```

### Start Database (Docker)
```bash
docker-compose up -d
```

### Stop Database (Docker)
```bash
docker-compose down
```

## Configuration
- **Application Config**: `src/main/resources/application.yml`
- **Database**: PostgreSQL running on `localhost:5432`
- **Server Port**: 8080
- **Database Credentials**: 
  - Username: `oms_user`
  - Password: `oms_password`
  - Database: `oms_db`
