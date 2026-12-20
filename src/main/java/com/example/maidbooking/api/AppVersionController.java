package com.example.maidbooking.api;

import com.example.maidbooking.application.AppVersionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public: whether the calling app is up to date. Both apps ask at start and when they come back on screen; the
 * answer's {@code update} is NONE, SOFT (offer the update) or HARD (the app can't be used until it is updated).
 */
@RestController
@RequestMapping("/api/v1")
@Access(Access.Level.PUBLIC)
public class AppVersionController {

    private final AppVersionService versions;

    public AppVersionController(AppVersionService versions) {
        this.versions = versions;
    }

    /**
     * @param app      {@code customer} or {@code partner}
     * @param platform {@code android} or {@code ios}
     * @param build    the installed build number (versionCode, CFBundleVersion). The apps also send {@code version}
     *                 (what people read, e.g. 1.0) for the logs; only the build decides.
     */
    @GetMapping("/app/version")
    public AppVersionService.VersionView version(@RequestParam(required = false) String app,
                                                 @RequestParam(required = false) String platform,
                                                 @RequestParam(required = false) Integer build) {
        return versions.check(app, platform, build);
    }
}
