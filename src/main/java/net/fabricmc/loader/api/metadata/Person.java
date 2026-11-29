package net.fabricmc.loader.api.metadata;

import java.util.Map;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code Person}：作者/贡献者。
 *
 * <p>{@link #of(String, Map)} 是宿主构造入口：上游 jar 不进运行期，所以实现由我们提供；
 * 成员语义（姓名 + 联系方式）与上游一致。
 */
public interface Person {

    String getName();

    ContactInformation getContact();

    static Person of(String name, Map<String, String> contact) {
        ContactInformation information = ContactInformation.of(contact);
        return new Person() {
            @Override
            public String getName() {
                return name;
            }

            @Override
            public ContactInformation getContact() {
                return information;
            }
        };
    }
}
