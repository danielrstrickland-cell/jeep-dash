package com.strickland.jeepdash.core;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Runs every public static void no-arg method (not starting with "_") of the listed test classes. */
public final class TestMain {
    static final Class<?>[] CLASSES = {
            CommuteTest.class,
            TransLogTest.class,
            XtoolFrameTest.class,
            HomeTest.class,
            OfflineStatusTest.class,
            MaintScheduleTest.class,
            DongleSessionTest.class,
            ProtocolsTest.class,
            CatalogTest.class,
            LiveValuesTest.class,
            PollSchedulerTest.class,
            PollRunnerTest.class,
            LayoutTest.class,
            LayoutCodecTest.class,
            DriveLogWriterTest.class,
            ReplayTest.class,
            LogNamesTest.class,
            ReleaseTagTest.class,
            CrashReportTest.class,
            DiagLogTest.class,
            KenwoodFrameTest.class,
            KenwoodCommandsTest.class,
            KenwoodProbeTest.class,
            KenwoodLinkTest.class,
            KenwoodSettingsTest.class,
            SoundAdaptTest.class,
            SoundTuneTest.class,
            SoundPlanTest.class,
            DspBandsTest.class,
            SoundHelpTest.class,
            KeepAliveTest.class,
            SettingsPackTest.class,
            ProfileRouteTest.class,
            RouteWatchTest.class,
            FftTest.class,
            BoxTuneTest.class,
            NoiseProfileTest.class,
            RoomFilterTest.class,
            TombstoneTest.class,
            SpectrumTest.class,
            VizTuneTest.class,
            SubPhysicsTest.class,
            GfxStatsTest.class,
            MilkPlaylistTest.class,
            DelayEstimatorTest.class,
            MotionTest.class,
            OrbitViewTest.class,
            CayenneWatchTest.class,
            CableTestTest.class,
            DurametricTest.class,
            CableEngineTest.class,
            CarCheckTest.class,
            WatchLayoutTest.class,
            DriveSceneTest.class,
            DayLightTest.class,
            DriveArtTest.class,
            GroundTest.class,
            LampLogicTest.class,
            KwpTest.class,
            SciCodesTest.class,
            ActuatorTestsTest.class,
            FastRefreshTest.class,
            GearsTest.class,
            Release2Test.class,
            Release3Test.class,
            Release4Test.class,
            Release5Test.class,
            JeepCenterTest.class,
            LabTest.class,
            TransSniffTest.class,
            KwpCodesTest.class,
            RunFigureTest.class,
            UnitsTest.class,
            NightHoursTest.class,
            FuelUseTest.class,
            TimingPulledTest.class,
            NowPlayingTest.class,
            AutoStartTest.class,
            SpeedVolumeTest.class,
            MusicLayoutTest.class,
            AlbumColorsTest.class,
            SpeedCorrectionTest.class,
            CarMotionTest.class,
            GravityTest.class,
            DashMenuTest.class,
            KindleBoardTest.class,
            DriveReportTest.class,
            LinkReportTest.class,
            VizLooksTest.class,
            ListenLogTest.class,
            PauseGateTest.class,
            RollingCaptureTest.class,
            StallWatchTest.class,
            EngineStopTest.class,
            TuneCompareTest.class,
            MisfireCodesTest.class,
            TuneLogTest.class,
            SpeedCalibrationTest.class,
            AutoNightTest.class,
            ValueScanTest.class,
            CrossCheckTest.class,
            NormalReadingsTest.class,
            TruckMotionTest.class,
            TruckRigTest.class,
            HoloFaceTest.class,
            HoloEffectsTest.class,
            QualityTest.class,
            SilveradoTest.class,
            SilveradoProbeTest.class,
            SilveradoRealTest.class,
            SilveradoFixesTest.class,
            SilveradoGmTest.class,
            GmScanTest.class,
            ObdCodeNamesTest.class,
            TruckTestTest.class,
            JeepWatchesTest.class,
            CodeSnapshotsTest.class,
            CodeDrivesTest.class,
            CharmCrawlTest.class,
            DownloadQueueTest.class,
            ManualContentsTest.class,
            MapTest.class,
            MapR2Test.class,
            NavTest.class,
            MapDlTest.class,
            AddressTest.class,
            MapExtrasTest.class,
            CorbettMapTest.class,
            MapR5Test.class,
            DotFilterTest.class,
            ButlerTest.class,
            SettingsTest.class,
            HomeGlassTest.class,
            ScenicTest.class,
            DriveWatchTest.class,
            EngineComputerTest.class, RamCodesTest.class, TrimScaleTest.class        // last: it changes which computer the labels speak of
    };

    public static void main(String[] args) {
        int passed = 0, failed = 0;
        for (Class<?> c : CLASSES) {
            for (Method m : c.getDeclaredMethods()) {
                int mod = m.getModifiers();
                if (!Modifier.isStatic(mod) || !Modifier.isPublic(mod) || m.getParameterCount() != 0
                        || m.getReturnType() != void.class || m.getName().startsWith("_")) continue;
                try {
                    m.invoke(null);
                    passed++;
                } catch (InvocationTargetException e) {
                    failed++;
                    System.out.println("FAIL " + c.getSimpleName() + "." + m.getName() + ": " + e.getCause());
                } catch (IllegalAccessException e) {
                    failed++;
                    System.out.println("FAIL " + c.getSimpleName() + "." + m.getName() + ": " + e);
                }
            }
        }
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
