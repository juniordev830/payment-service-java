# Horário criadoEm estável na demonstração de pagamentos

O instante UTC que acompanha o HTTP 201 representa o registro persistido.
Ele deve ser igual ao consultado pelo `Location` e não mudar quando a
simulação registra um desfecho.

- Gere o instante na precisão de microssegundos que o armazenamento
  demonstrativo usa. O tipo, o nome do campo e o formato ISO em UTC não mudam.
- Não altere valores, autorização, regras de status ou esquema.
- O teste usa API HTTP real em localhost e grava apenas um registro fictício no
  H2 volátil; não há cobrança, integração ou dado financeiro real.
