package com.wallet.boot;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Controller;
import org.springframework.validation.Validator;
import org.springframework.validation.beanvalidation.OptionalValidatorFactoryBean;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Boot MVC 기본 설정으로 API 응답 표현이 달라지지 않도록 명시적으로 구성하는 MVC 설정. */
@Configuration
@ComponentScan(basePackages = "com.wallet", useDefaultFilters = false,
    includeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = Controller.class))
public class WebMvcConfiguration implements WebMvcConfigurer {
    // 구체적인 Jakarta Validator 타입을 선언해 Boot가 별도 검증기를 추가하지 않도록 한다.
    @Bean("org.springframework.validation.beanvalidation.OptionalValidatorFactoryBean#0")
    @Primary
    public OptionalValidatorFactoryBean mvcBeanValidator() {
        return new OptionalValidatorFactoryBean();
    }

    @Override
    public Validator getValidator() {
        return mvcBeanValidator();
    }
}
