package com.agentplatform;

import com.agentplatform.lifecycle.GitOpsSyncService;
import com.agentplatform.lifecycle.SessionRouter;
import com.agentplatform.repository.AgentRepository;
import com.agentplatform.repository.InMemoryStorage;
import com.agentplatform.repository.RunRepository;
import com.agentplatform.telemetry.OpenTelemetryGenAIService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Bean
    public InMemoryStorage inMemoryStorage() {
        return new InMemoryStorage();
    }

    @Bean
    public GitOpsSyncService gitOpsSyncService() {
        return new GitOpsSyncService();
    }

    @Bean
    public SessionRouter sessionRouter() {
        return new SessionRouter();
    }

    @Bean
    public OpenTelemetryGenAIService openTelemetryGenAIService() {
        return new OpenTelemetryGenAIService();
    }
}
