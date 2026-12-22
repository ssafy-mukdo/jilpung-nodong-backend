# Code Convention

프로젝트에서 사용하는 네이밍·패키지 구조·코드 작성 규칙입니다.

## 기본 네이밍

- 클래스·인터페이스·enum·record는 `PascalCase`, 필드·메서드는 `camelCase`, 패키지는 소문자로 작성합니다.
- 타입명과 파일명을 일치시키고, 회원 도메인은 `Member`로 통일합니다.
- 약어는 `Jwt`, `Faq`, `Jev`, `Llm`으로 표기합니다.
- DB 컬럼은 snake_case이며 PK도 `member_id`, `room_id`, `message_id`를 유지합니다.

## 역할별 클래스명

| 구분 | 규칙 | 예시 |
| --- | --- | --- |
| Controller | 도메인 + Controller | MemberController |
| Service | 도메인 + Service | ChatMessageService |
| Mapper | 도메인 + Mapper | MemberMapper |
| Entity | 도메인 | Member, RefreshToken |
| 설정 | 대상 + Config | SecurityConfig |
| 설정값 | 대상 + Properties | JwtProperties |
| 예외 | 원인 + Exception | MemberNotFoundException (네이밍 예시) |
| 테스트 | 대상 + Test | MemberServiceTest |

- Service는 초기에는 인터페이스·Impl 분리 없이 작성합니다.
- Mapper는 인터페이스로 작성하고 XML 파일명을 맞춥니다: `MemberMapper.java`, `MemberMapper.xml`.
- 책임을 구분해야 하면 이름에 표시합니다: `FaqSearchService`.

## DTO

| 구분 | 규칙 | 예시 |
| --- | --- | --- |
| 요청 | 행위 + 도메인 + Request | CreateMemberRequest, UpdateMemberRequest, CreateChatRoomRequest |
| 전용 응답 | 행위 + 도메인 + Response | CreateMemberResponse (네이밍 예시) |
| 공용 응답 | 도메인 + Response | MemberResponse, TokenResponse |
| 조회 형태별 응답 | 도메인 + 조회 형태 + Response | ChatMessageCursorResponse |

- 자체로 의미가 명확하면 `LoginRequest`처럼 간단히 작성합니다.
- `Dto` 접미사는 붙이지 않으며, 의미와 필드가 같은 응답은 재사용합니다.
- 본문이 없는 요청·응답에는 빈 DTO를 만들지 않습니다. Entity를 API 응답으로 직접 반환하지 않습니다.
- 계층 간 공유 DTO·record는 별도 파일로 작성합니다. 예: `dto/auth/IssuedTokens.java`. `AuthService.IssuedTokens`처럼 중첩 타입으로 두지 않습니다.
- 내부 전달 객체는 역할에 맞게 이름을 짓고, API 요청·응답이 아니면 Request·Response를 붙이지 않아도 됩니다.

## 패키지

```text
com.ssafy.jilpungnodong
├── config
├── controller
├── service
├── mapper
├── entity
├── dto
│   ├── member
│   ├── auth
│   └── chat
├── security
│   └── jwt
├── response
└── exception
```

- 단순한 계층별 구성을 유지합니다.
- 설정 클래스는 config, 실제 보안 처리는 security, JWT 발급·설정값은 security.jwt에 둡니다.
- 구조를 DDD로 전환한 것은 아닙니다. FK 종속 관계나 브랜치명으로 애그리거트를 결정하지 않습니다.

## Entity

- Getter, protected 기본 생성자, private 전체 생성자·Builder를 사용합니다.
- 공개 Setter 없이 정적 `create(...)` 메서드로 생성합니다. Setter가 없다는 이유만으로 완전한 불변 객체인 것은 아닙니다.
- MyBatis를 사용하므로 JPA의 Entity·Table 어노테이션을 추가하지 않습니다.
- 시간은 Instant / DB TIMESTAMPTZ를 사용합니다.
- BaseEntity는 Getter만 제공합니다. 생성·수정 시간이 모두 있으면 BaseEntity를 상속합니다. 생성 시각만 필요한 ChatMessage는 createdAt을 직접 가집니다.
- DB 기본값은 최초 생성에 적용되며 수정 시각은 UPDATE SQL에서 갱신합니다.

```java
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class Example extends BaseEntity {

    private Long exampleId;

    private String name;

    public static Example create(String name) {
        return Example.builder()
                .name(name)
                .build();
    }
}
```

## 공백·줄바꿈·주석

- 클래스 시작 후, 필드와 메서드 사이, 메서드 사이에 빈 줄 한 줄을 둡니다.
- 메서드 본문 시작·끝에는 불필요한 빈 줄을 두지 않습니다.
- 검증 → 조회 → 처리 → 반환처럼 동작이 바뀌는 지점에 빈 줄을 둡니다.
- 들여쓰기 포함 120자 이내에 자연스럽게 들어가는 선언·호출은 한 줄로 작성합니다. 매개변수 개수만으로 줄을 나누지 않습니다.
- 넘는 경우 괄호 다음부터 인자를 한 줄에 하나씩 쓰고 닫는 괄호도 별도 줄에 둡니다.
- 어노테이션·복잡한 표현으로 읽기 어려우면 짧아도 나눌 수 있습니다. Builder는 호출별로 줄을 나누고, record도 길이·가독성을 기준으로 나눕니다.
- 코드로 드러나는 설명 주석은 제거하고, 보안·제약·동시성 등 중요한 이유만 남깁니다.

```java
public class ExampleService {

    private final ExampleMapper exampleMapper;

    public Result create(String name, String description, Long memberId) {
        validate(name);

        Example example = Example.create(name, description, memberId);
        exampleMapper.insert(example);

        return Result.from(example);
    }
}
```

## API·검증

- 성공은 ApiResponse, 실패는 ErrorResponse를 사용하며 204에는 본문을 넣지 않습니다.
- 회원 ID는 검증된 인증 정보에서 가져옵니다. 클라이언트의 회원 ID·권한을 신뢰하지 않습니다.
- 채팅방 소유권을 검증하고, 타인 방은 403 `CHAT_ROOM_FORBIDDEN`, 없는 방은 404 `CHAT_ROOM_NOT_FOUND`로 구분합니다.
- DB 제약과 서비스 검증의 역할을 구분합니다. 예: 복합 FK 외에 답변 대상이 USER인지 서비스에서도 확인합니다.
- 기능별로 의미 있는 정상·실패 경로를 검증한 후 커밋합니다. DB 제약·동시성·롤백은 PostgreSQL 통합 테스트로 확인합니다.
- 기능 구현과 무관한 형식 변경·설정 변경을 섞지 않습니다.
