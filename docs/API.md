# API — Siga o DTO de criação até o controlador, o repositório e a entidade Pagamento. A configuração do Spring e o pom.xml documentam a camada de persistência.

O Spring Boot abre a API local no loopback por padrão. O controlador encaminha as leituras e gravações ao repositório JPA. A configuração e eventuais dependências estão no README e no pom.xml.

| Recurso | Comportamento |
| --- | --- |
| `GET /api/pagamentos` | Lista registros por data e id decrescentes. Aceita status, page (padrão 0) e size (padrão 20, máximo 50). |
| `GET /api/pagamentos/{id}` | Retorna um pagamento. Id ausente no banco recebe 404. |
| `POST /api/pagamentos` | Registra valor de pelo menos 0,01, até dez dígitos inteiros e duas casas decimais, com código de moeda de três letras. Retorna 201, o registro criado e `Location` relativo à URL do POST. Opcionalmente, aceita `Idempotency-Key` (veja abaixo). |
| `PUT /api/pagamentos/{id}/status` | Registra um desfecho APROVADO, RECUSADO ou CANCELADO. PENDENTE recebe 400; transição conflitante recebe 409. |
| `GET /api/pagamentos/resumo` | Conta registros por status e no total. |
| `GET /api/pagamentos/resumo/moeda` | Recebe moeda, opcionalmente `status` (enum em maiúsculas), e soma os registros correspondentes. Omitir o status inclui pendentes e todos os demais estados. |
| `GET /api/pagamentos/status` | Retorna a sinalização simples de disponibilidade. |

```bash
curl -H "Authorization: Bearer $PAYMENT_READ_TOKEN" \
  'http://127.0.0.1:8080/api/pagamentos?status=PENDENTE&size=10'
```

Apenas o status de disponibilidade é público; todas as demais rotas exigem token de serviço configurado. POST e PUT exigem token administrativo. Repetir PUT com o mesmo desfecho é idempotente. POST sem chave preserva o comportamento anterior (nova entrada por chamada). O banco H2 padrão é em memória.

## Repetição segura de criação (escopo local)

| Solicitação autenticada como administrador | Resultado |
| --- | --- |
| Chave inédita, corpo válido | 201 com registro e Location |
| Mesma chave, mesmo valor numérico e mesma moeda (sem distinguir maiúsculas) | 200 com registro atual e mesmo Location |
| Mesma chave, valor ou moeda divergente | 409 sem criar outra entrada |
| Chave vazia, repetida em mais de um cabeçalho, inválida ou acima de 128 caracteres | 400 antes da gravação |

Envie uma chave ASCII aleatória de 1 a 128 caracteres no formato `[A-Za-z0-9._~-]+`, sem dados pessoais, credenciais ou informações financeiras. A comparação das chaves diferencia maiúsculas. A validação de corpo e a autorização continuam obrigatórias, inclusive no replay. A chave é guardada como digest SHA-256 exclusivo e não integra nenhuma representação JSON do pagamento. As criações com chave são serializadas em uma única instância; não há garantia de replay entre processos ou reinícios com banco em memória. A chave não expira enquanto o registro existir. Antes de acessar pela internet são necessários isolamento por identidade e armazenamento durável, além dos demais critérios em [PRODUCTION_READINESS.md](PRODUCTION_READINESS.md).

A API recusa JSON com propriedades duplicadas (HTTP 400, erro genérico de corpo), antes de criar ou alterar qualquer registro. O valor é representado como BigDecimal. O resumo por moeda é uma soma de registros e inclui valores pendentes.

Implementação em [src/main/java/br/com/joao/pagamentos/PagamentoController.java](../src/main/java/br/com/joao/pagamentos/PagamentoController.java). [Guia do código](ENGENHARIA_REVERSA.md).
