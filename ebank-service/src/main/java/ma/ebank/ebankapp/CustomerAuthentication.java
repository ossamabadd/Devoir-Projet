package ma.ebank.ebankapp;

import feign.RequestInterceptor;
import ma.ebank.security.BankSecurity.InternalKey;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CustomerAuthentication {
    @Bean
    RequestInterceptor authenticateCustomerLookup(InternalKey key) {
        return request -> request.header("X-Bank-Internal", key.value());
    }
}
