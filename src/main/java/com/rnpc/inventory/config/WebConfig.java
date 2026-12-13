package com.rnpc.inventory.config;


import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.HiddenHttpMethodFilter;

@Configuration
public class WebConfig {

    // other configuration...

    @Bean(name = "customHiddenHttpMethodFilter")
    public HiddenHttpMethodFilter hiddenHttpMethodFilter() {
        return new HiddenHttpMethodFilter();
    }

    // There is deliberately no static mapping for public/images/ (batch S1): uploads there include
    // client IDs and payment receipts, so every file is served by com.rnpc.inventory.files
    // .FileController, which checks who is asking.
}
