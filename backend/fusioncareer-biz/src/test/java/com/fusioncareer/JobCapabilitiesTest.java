package com.fusioncareer;

import cn.dev33.satoken.stp.StpUtil;
import com.fusioncareer.common.R;
import com.fusioncareer.config.JobCapabilitiesProperties;
import com.fusioncareer.controller.JobCapabilitiesController;
import com.fusioncareer.dto.res.JobCapabilitiesResponse;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mock;

class JobCapabilitiesTest {

    @Test
    void defaultsToAllFeaturesDisabled() {
        JobCapabilitiesProperties readProperties = new JobCapabilitiesProperties();

        JobCapabilitiesResponse readCapabilities = readCapabilities(readProperties, 7L, false);

        assertThat(readCapabilities).isEqualTo(
                new JobCapabilitiesResponse(false, false, false, false));
        assertThat(readProperties.isEnabledFor(7L)).isTrue();
    }

    @Test
    void enablesConfiguredFeaturesForPilotUser() {
        JobCapabilitiesProperties readProperties = enabledProperties();
        readProperties.setPilotUserIds(new LinkedHashSet<>(Set.of(7L, 8L)));

        JobCapabilitiesResponse readCapabilities = readCapabilities(readProperties, 7L, false);

        assertThat(readCapabilities).isEqualTo(
                new JobCapabilitiesResponse(true, true, false, true));
    }

    @Test
    void enablesAdminFeatureOnlyForAdmin() {
        JobCapabilitiesProperties readProperties = enabledProperties();

        JobCapabilitiesResponse readCapabilities = readCapabilities(readProperties, 7L, true);

        assertThat(readCapabilities).isEqualTo(
                new JobCapabilitiesResponse(true, true, true, true));
    }

    @Test
    void disablesAllFeaturesOutsidePilot() {
        JobCapabilitiesProperties readProperties = enabledProperties();
        readProperties.setPilotUserIds(Set.of(8L));

        JobCapabilitiesResponse readCapabilities = readCapabilities(readProperties, 7L, true);

        assertThat(readCapabilities).isEqualTo(
                new JobCapabilitiesResponse(false, false, false, false));
    }

    @Test
    void writeCapabilityRequiresReadCapability() {
        JobCapabilitiesProperties readProperties = enabledProperties();
        readProperties.setFavoritesReadEnabled(false);

        JobCapabilitiesResponse readCapabilities = readCapabilities(readProperties, 7L, false);

        assertThat(readCapabilities.favoritesReadEnabled()).isFalse();
        assertThat(readCapabilities.favoritesWriteEnabled()).isFalse();
    }

    @Test
    void bindsCommaSeparatedPilotUserIds() {
        MapConfigurationPropertySource readSource = new MapConfigurationPropertySource(Map.of(
                "job-features.favorites-read-enabled", "true",
                "job-features.pilot-user-ids", "7, 8,9"));

        JobCapabilitiesProperties readProperties = new Binder(readSource)
                .bind("job-features", Bindable.of(JobCapabilitiesProperties.class))
                .orElseThrow(() -> new AssertionError("job-features should bind"));

        assertThat(readProperties.isFavoritesReadEnabled()).isTrue();
        assertThat(readProperties.getPilotUserIds()).containsExactly(7L, 8L, 9L);
        assertThat(readProperties.isEnabledFor(7L)).isTrue();
        assertThat(readProperties.isEnabledFor(10L)).isFalse();
    }

    private JobCapabilitiesProperties enabledProperties() {
        JobCapabilitiesProperties createProperties = new JobCapabilitiesProperties();
        createProperties.setFavoritesReadEnabled(true);
        createProperties.setFavoritesWriteEnabled(true);
        createProperties.setLabelsAdminEnabled(true);
        createProperties.setLabelsPublicEnabled(true);
        return createProperties;
    }

    private JobCapabilitiesResponse readCapabilities(
            JobCapabilitiesProperties readProperties,
            long readUserId,
            boolean readAdmin) {
        JobCapabilitiesController readController = new JobCapabilitiesController(readProperties);
        try (MockedStatic<StpUtil> readToken = mockStatic(StpUtil.class)) {
            readToken.when(StpUtil::getLoginIdAsLong).thenReturn(readUserId);
            readToken.when(() -> StpUtil.hasRole("ADMIN")).thenReturn(readAdmin);
            R<JobCapabilitiesResponse> readResponse = readController.readCapabilities(
                    mock(HttpServletResponse.class));
            return readResponse.getData();
        }
    }
}
