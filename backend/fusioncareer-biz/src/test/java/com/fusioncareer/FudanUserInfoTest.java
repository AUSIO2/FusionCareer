package com.fusioncareer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fusioncareer.service.FudanV3UserInfo;
import com.fusioncareer.service.impl.FudanSsoServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FudanUserInfoTest {
    private final FudanSsoServiceImpl readService = new FudanSsoServiceImpl(
            null, null, null, null, new ObjectMapper(), null, null, null, null, null);

    @Test
    void parseObservedV3Contract() throws Exception {
        // 字段结构来自 2026-10-07 的真实 v3 响应，值全部使用虚构测试数据。
        var readInfo = new ObjectMapper().readTree("""
                {"user_type":"本校学生","user_id":"202600001","user_name":"测试同学",
                "mobile":"13800000000","sessionId":"test-session","department":"100286",
                "email":"test@example.test"}
                """);
        FudanV3UserInfo readIdentity = FudanV3UserInfo.parse(readInfo);

        assertThat(readIdentity).isEqualTo(new FudanV3UserInfo(
                "202600001", "测试同学", "13800000000", "test@example.test",
                "本校学生", "test-session", "100286"));
    }

    @Test
    void ignoreAliasesNestedWrappersAndUnknownFields() throws Exception {
        var readInfo = new ObjectMapper().readTree("""
                {"user_id":"202600001","userId":"legacy-account","user_name":"测试同学",
                "userName":"202600001","realName":"旧格式姓名","phone":"legacy-phone",
                "mail":"legacy@example.test","majorName":"猜测专业",
                "data":{"user_id":"nested-account","user_name":"嵌套姓名"},
                "future_field":"ignored"}
                """);
        FudanV3UserInfo readIdentity = FudanV3UserInfo.parse(readInfo);

        assertThat(readIdentity.userId()).isEqualTo("202600001");
        assertThat(readIdentity.userName()).isEqualTo("测试同学");
        assertThat(readIdentity.mobile()).isNull();
        assertThat(readIdentity.email()).isNull();
    }

    @Test
    void rejectMissingCanonicalIdentity() throws Exception {
        var readInfo = new ObjectMapper().readTree("""
                {"userId":"legacy-account","sub":"oidc-sub","uid":"oidc-uid",
                "username":"legacy-username","data":{"user_id":"nested-account"}}
                """);

        assertThatThrownBy(() -> FudanV3UserInfo.parse(readInfo))
                .hasMessageContaining("user_id");
    }

    @Test
    void rejectNonTextCanonicalFields() throws Exception {
        var readInfo = new ObjectMapper().readTree("""
                {"user_id":202600001,"user_name":true,"mobile":13800000000,
                "email":{"value":"test@example.test"}}
                """);

        assertThatThrownBy(() -> FudanV3UserInfo.parse(readInfo))
                .hasMessageContaining("user_id");
    }

    @Test
    void describeV3SchemaWithoutValues() throws Exception {
        var readInfo = new ObjectMapper().readTree("""
                {"user_type":"本校学生","user_id":"202600001","user_name":"测试同学",
                "mobile":"13800000000","sessionId":"test-session","department":"100286",
                "email":"test@example.test","nested":{"enabled":true},"roles":["student"]}
                """);

        String readSchema = ReflectionTestUtils.invokeMethod(
                readService, "describeUserInfoSchema", readInfo);

        assertThat(readSchema).contains(
                "$.user_type:string",
                "$.user_id:string",
                "$.user_name:string",
                "$.mobile:string",
                "$.sessionId:string",
                "$.department:string",
                "$.email:string",
                "$.nested.enabled:boolean",
                "$.roles:array",
                "$.roles[]:string");
        assertThat(readSchema).doesNotContain(
                "本校学生", "202600001", "测试同学", "13800000000",
                "test-session", "100286", "test@example.test", "student");
    }

}
