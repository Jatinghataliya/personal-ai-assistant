package com.personalassistant.llmgateway.configuration;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;

@Configuration
public class ProviderHttpClientConfiguration {
    @Bean
    RestClient.Builder providerRestClientBuilder(ObservationRegistry observations,
                                                  @Value("${llm.provider-timeout:75s}") Duration timeout) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(timeout);
        return RestClient.builder().requestFactory(factory).observationRegistry(observations);
    }

    @Bean
    public RetryTemplate providerRetryTemplate() {
        return new RetryTemplate(RetryPolicy.withMaxRetries(0));
    }
}
