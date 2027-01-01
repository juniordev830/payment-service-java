# Checklist de preparação para implantação — Payment Service Java

> **Estado atual: protótipo local. NÃO implantar como processador de pagamentos reais.**
> Este documento é um plano técnico e não certifica conformidade, segurança ou prontidão de produção.

## Contrato e limitações verificadas na documentação do projeto

- A aplicação usa Java 17, Spring Boot, Spring Data JPA e H2 para desenvolvimento e testes.
- A API está limitada a `127.0.0.1` e só o endpoint `GET /api/pagamentos/status` é público.
- No modo compartilhado, tokens estáticos controlam leitura e escrita, sem usuários. No modo por titular, um digest identifica cada conta fictícia e todas as operações filtram seus registros. Não é identidade de produção.
- A API registra pagamentos demonstrativos com status inicial `PENDENTE`; não realiza liquidação financeira.
- O endpoint de listagem é paginado. Em modo por titular, os IDs externos são opacos e distintos, evitando a exposição da sequência interna comum; o modo compartilhado continua sem isolamento. Não implica ausência de canais laterais.
- O catálogo local limita novas entradas por titular (ou modo compartilhado); não é uma quota de memória global nem proteção contra abuso de tráfego.
- Não inserir PAN, CVV, senhas, dados bancários ou dados pessoais reais nos exemplos, logs ou banco H2.

## Registro local de decisões de autorização

O logger `payment.authorization.audit` registra, em nível INFO, decisões do filtro
para pedidos autenticados cujo método não seja GET ou HEAD: acesso concedido à
credencial administrativa ou negado à credencial de leitura. Esses eventos não
contêm token, corpo, rota, identificador de pagamento ou IP. Pedidos sem credencial
válida não produzem esse evento.

Em modo por titular, o mesmo logger registra o identificador opaco configurado e o status HTTP observado quando o handler termina, ou um desfecho genérico se a exceção for propagada. Tokens, digests, chaves de idempotência e corpo não são registrados pelo logger. Não use dados pessoais para identificar contas.

Esse registro local não é uma trilha persistente, nem uma prova de liquidação ou de auditoria operacional. Não atende por si só aos requisitos de implantação externa.

## Bloqueadores antes de acesso pela internet

| Área | Risco / lacuna | Critério objetivo de aceite |
| --- | --- | --- |
| Identidade | Contas estáticas/digest por titular são demonstração, sem provedor de identidade nem modelo granular | Login ou autenticação de serviço com identidades rotacionáveis; matriz de papéis definida |
| Autorização | Isolamento local por titular verificado (não disponível no modo compartilhado); sem matriz de papéis de produção | Matriz de papéis, regressões de acesso por recurso e isolamento em implantação real |
| Transporte | Configuração atual é apenas local | TLS na borda, proxy configurado e revisão de cabeçalhos e CORS |
| Persistência | H2 volátil; não migrar dados persistentes anteriores sem estratégia específica | PostgreSQL com migrações versionadas, backup, restauração testada e permissões mínimas |
| Integridade | POST sem chave pode duplicar; chave opcional protege apenas uma instância local | Tornar chave obrigatória por identidade quando apropriado, persistência durável, testes entre instâncias e recuperação |
| Segredos | Tokens em variáveis de ambiente | Gerenciador de segredos, rotação, logs sem credenciais e procedimento de revogação |
| Observabilidade | Ausência de plano operacional completo | Logs estruturados sem dados sensíveis, métricas, alertas e IDs de correlação |
| Abuso | Limites de tráfego não documentados | Rate limit por identidade/IP confiável, limites de payload, timeout e testes de abuso |
| Ciclo de estados | Transições simuladas e irreversíveis implementadas localmente; não são estados financeiros reais | Máquina de estados do domínio real, permissões granulares e testes de operações/reconciliação |
| Operação | Sem evidência de restauração/reversão | Pipeline com testes e análise de dependências, deploy reversível e runbook |

## Ordem sugerida de implementação

1. **Especificar a fronteira de confiança:** definir atores, recursos, ambientes, fluxos, ameaça de replay e escopo dos tokens. Modelar permissões antes de ampliar endpoints.
2. **Evoluir identidade e isolamento:** preservar o isolamento demonstrado por titular (MockMvc e HTTP real), modelar papéis e validar em ambiente operacional.
3. **Evoluir a criação idempotente:** a chave opcional e o digest exclusivo já protegem retries locais, inclusive concorrentes; o digest local já é vinculado ao titular quando configurado; garantir replay durável e testar múltiplas instâncias.
4. **Migrar persistência com segurança:** criar migrações, índices e estratégias de retenção, executar testes com PostgreSQL real no CI e testar recuperação de backup.
5. **Endurecer a borda:** terminar TLS, configurar proxy confiável, limites de requisição, CORS restrito e política de logs; validar cabeçalhos e erros em testes.
6. **Validar ponta a ponta:** teste de carga controlado, falhas de banco, falha de rede, tentativas de abuso e regressão de autorização. Documentar resultados observados, não presumidos.

## Roteiro de validação local

```bash
./mvnw test
```

No Windows:

```powershell
.\mvnw.cmd test
```

Os comandos acima verificam a suíte existente, **não** os bloqueadores listados aqui. Não confundir o sucesso do CI com aprovação para exposição pública.

## Requisitos para eventual integração financeira

- Usar somente ambiente **sandbox** de provedor reconhecido, sem dados de cartão reais.
- Validar assinaturas e proteção contra replay de webhooks, além de reprocessamento idempotente.
- Delegar captura de dados de cartão ao provedor; avaliar obrigações regulatórias e de PCI DSS com especialistas antes de qualquer operação real.
- Registrar conciliação, auditoria e procedimentos para estornos, falhas e disputas.

## Definição de pronto

A implantação externa só deve ser considerada depois que cada linha do quadro de bloqueadores tiver implementação revisada, testes automatizados e evidência operacional. Até lá, manter bind local e dados sintéticos.

## Ensaio local de HTTPS e rotação por titular

Use JDK 17, Python 3.11+ e OpenSSL 3 em um ambiente local. O ensaio usa
apenas o JAR de demonstração, com uma base H2 em memória a cada execução.

```sh
bash ./mvnw clean package
python3 scripts/verify_local_tls.py target/microsservico-pagamentos-0.2.0.jar
```

O teste cria um certificado temporário para 127.0.0.1, habilita TLS 1.2 e 1.3
e exige que o cliente valide o certificado e o endereço. Em um diretório
temporário privado, o Spring lê o arquivo `PAYMENT_OWNER_TOKENS` via
`configtree`. Só o identificador fictício e o resumo da credencial são
gravados nesse arquivo. O cliente verifica o status público (200), a
listagem sem credencial (401) e o acesso do titular (200).

Para testar a rotação, o ensaio troca o arquivo de forma atômica e reinicia
a aplicação. A credencial substituída precisa retornar 401 e a nova, 200.
O ensaio também verifica se os logs contêm as credenciais ou seus resumos.
A aplicação lê a configuração na inicialização. Alterar o arquivo sem
reiniciar mantém a credencial anterior ativa no processo em execução.

### Evidências ainda necessárias na hospedagem

- Registrar o ambiente, a versão e a data da verificação, sem copiar segredos.
- Confirmar que somente o proxy autorizado alcança a porta local. Comprovar
  as regras de rede e a política de encaminhamento de cabeçalhos.
- Validar o nome DNS e a cadeia do certificado real, a renovação e o bloqueio
  do tráfego sem TLS antes de enviar qualquer credencial.
- Em ambiente de teste, usar a identidade do serviço para montar uma versão
  do segredo com permissão de leitura mínima. Substituir a versão, reiniciar
  todas as réplicas, confirmar 401 para a antiga e 200 para a nova em cada uma
  e revogar a versão anterior. Se a troca falhar, manter a rota bloqueada e
  emitir uma nova credencial de recuperação.

O ensaio local não comprova a configuração de um provedor de hospedagem.
A publicação externa continua bloqueada pelos critérios deste documento.
