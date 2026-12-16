package com.streamhub.integrations;

/** Teste de conexão de um serviço externo (botão "Testar" dos Ajustes). Cada módulo testa os serviços que usa. */
public interface ServiceCheck {
    boolean handles(Svc svc);

    /** A mensagem de sucesso (ex.: "Versão 1.2"); lança exceção se falhar. */
    String check(Svc svc) throws Exception;
}
