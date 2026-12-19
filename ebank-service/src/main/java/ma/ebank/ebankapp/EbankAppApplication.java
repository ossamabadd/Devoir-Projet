package ma.ebank.ebankapp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

@org.springframework.context.annotation.Import(ma.ebank.security.BankSecurity.class)
@SpringBootApplication
@EnableFeignClients
public class EbankAppApplication {
    public static void main(String[] args) {
        SpringApplication.run(EbankAppApplication.class, args);
    }
}
