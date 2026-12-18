---
inclusion: fileMatch
fileMatchPattern: "**/*Controller.java"
---

# REST API Design Rules (Controllers Only)
- Always return `ResponseEntity<T>` with explicit HTTP status codes (`201 Created` for POST, `200 OK` for GET/PUT, `204 No Content` for DELETE).
- Annotate request body parameters with `@Valid`.
- Keep controller methods thin: delegate all business logic to the Service layer.
