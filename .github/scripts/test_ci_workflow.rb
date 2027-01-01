require 'yaml'
require 'set'
require 'open3'
require 'tmpdir'

root = ARGV.fetch(0, File.expand_path('../..', __dir__))
load_yaml = YAML.respond_to?(:unsafe_load_file) ? YAML.method(:unsafe_load_file) : YAML.method(:load_file)
workflow = load_yaml.call(File.join(root, '.github/workflows/android.yml'))
project = load_yaml.call(File.join(root, 'appleApp/project.yml'))
jobs = workflow.fetch('jobs')

def check(condition, message)
  raise message unless condition
end

def commands(job)
  job.fetch('steps').map { |step| step['run'] || step.dig('with', 'script') }.compact.join("\n")
end

linux = %w[build-linux build-fdroid]
apple = %w[build-ios build-macos]
builds = linux + apple + %w[build-windows]
check(jobs.keys.to_set == (builds + %w[lint upload publish-google-play]).to_set, 'CI jobs changed without preserving the validation graph')
builds.each do |id|
  check(Array(jobs.fetch(id).fetch('needs')) == ['lint'], "#{id} must start after the fast lint gate")
  %w[push pull_request].each do |event|
    check(jobs.fetch(id).fetch('if').include?("github.event_name == '#{event}'"), "Automatic #{event} builds must include #{id}")
  end
end
dispatches = {
  'all' => builds,
  'linux' => linux,
  'apple' => apple,
  'android-desktop' => %w[build-linux],
  'ios' => %w[build-ios],
  'macos' => %w[build-macos],
  'windows' => %w[build-windows],
  # 'web' => %w[build-web],
  'fdroid' => %w[build-fdroid],
  'google-play' => [],
}
triggers = workflow['on'] || workflow[true]
%w[push pull_request].each do |event|
  check(triggers.dig(event, 'branches') == %w[master release develop], "#{event} must automatically validate the maintained branches")
end
check(triggers.dig('push', 'tags') == ['**', '!plugin-sdk-v*'], 'App releases must retain tag builds without handling SDK tags')
check(triggers.dig('push', 'paths-ignore') == ['**.md', '**.yml'], 'Branch pushes must retain the existing documentation and YAML exclusions')
check(triggers.dig('workflow_dispatch', 'inputs', 'target', 'options').to_set == dispatches.keys.to_set, 'Every supported dispatch target must be selectable')
dispatches.each do |target, expected|
  selected = builds.select { |id| jobs.fetch(id).fetch('if').scan(/inputs\.target == '([^']+)'/).flatten.include?(target) }
  check(selected.to_set == expected.to_set, "The #{target} dispatch must preserve its platform checks")
end
groups = builds.map do |id|
  concurrency = jobs.fetch(id).fetch('concurrency')
  group = concurrency.fetch('group')
  check(group.include?('${{ github.workflow }}-${{ github.ref }}-job-') && !group.include?('github.job'), "#{id} must deduplicate runs of the same platform and ref")
  check(concurrency.fetch('cancel-in-progress') == "${{ !startsWith(github.ref, 'refs/tags/') }}", "#{id} must cancel obsolete branch builds without canceling release jobs")
  group
end
check(groups.uniq.size == builds.size, 'Independent platforms must not cancel each other')

other_workflows = %w[static plugin-sdk dependabot update-plugin-catalog].to_h do |name|
  [name, load_yaml.call(File.join(root, ".github/workflows/#{name}.yml"))]
end
other_triggers = other_workflows.transform_values { |config| config['on'] || config[true] }
check(other_triggers.dig('static', 'push', 'branches') == ['master'], 'static must automatically run on master')
check(other_workflows.dig('static', 'permissions', 'contents') == 'read', 'static must keep read-only repository contents permission')
static_refresh = other_workflows.fetch('static').fetch('jobs').fetch('build').fetch('steps').find { |step| step['run'].to_s.include?('update_plugin_catalog.py') && step['run'].to_s.include?('docs/plugins/index.json') }
check(
  static_refresh && static_refresh['run'].to_s.include?('--overrides .github/plugin-catalog-overrides.json'),
  'static must pass --overrides .github/plugin-catalog-overrides.json when refreshing the plugin catalog'
)
check(other_triggers.dig('plugin-sdk', 'pull_request', 'paths') == ['feature/plugin/sdk/**', 'README.md', 'LICENSE', '.github/workflows/plugin-sdk.yml'], 'SDK changes must automatically validate on pull requests')
check(other_triggers.dig('plugin-sdk', 'push', 'tags') == ['plugin-sdk-v*'], 'SDK releases must retain their own tag trigger')
check(other_workflows.dig('plugin-sdk', 'jobs', 'publish', 'if') == "github.event_name == 'push' && startsWith(github.ref, 'refs/tags/plugin-sdk-v')", 'SDK PRs and manual validations must not publish to npm')
%w[static plugin-sdk update-plugin-catalog].each do |name|
  check(other_triggers.fetch(name).key?('workflow_dispatch'), "#{name} must retain manual dispatch")
end
check(other_workflows.dig('dependabot', 'jobs', 'dependabot', 'if') == "github.event.pull_request.user.login == 'dependabot[bot]' && github.repository == 'flaresocialapp/Flare'", 'Dependabot automation must target the migrated repository')

catalog_sync = other_workflows.fetch('update-plugin-catalog')
catalog_schedule = Array(other_triggers.dig('update-plugin-catalog', 'schedule'))
check(catalog_schedule.any? { |entry| entry.is_a?(Hash) && !entry['cron'].to_s.strip.empty? }, 'update-plugin-catalog must run on a cron schedule')
check(catalog_sync.dig('permissions', 'contents') == 'write' && catalog_sync.dig('permissions', 'pull-requests') == 'write', 'update-plugin-catalog must request write permissions for contents and pull requests')
check(catalog_sync.dig('concurrency', 'cancel-in-progress') == false && !catalog_sync.dig('concurrency', 'group').to_s.strip.empty?, 'update-plugin-catalog must serialize runs without cancellation')
catalog_job = catalog_sync.fetch('jobs').fetch('update')
check(catalog_job['if'] == "github.repository == 'flaresocialapp/Flare'", 'update-plugin-catalog must only run on flaresocialapp/Flare')
catalog_steps = catalog_job.fetch('steps')
catalog_checkout = catalog_steps.find { |step| step['uses'] == 'actions/checkout@v7' }
check(
  catalog_checkout &&
    catalog_checkout.dig('with', 'ref') == 'master' &&
    catalog_checkout.dig('with', 'fetch-depth') == 0 &&
    catalog_checkout.dig('with', 'filter') == 'blob:none' &&
    catalog_checkout.dig('with', 'persist-credentials') == false,
  'update-plugin-catalog must checkout master with full commit graph, blobless filter, and no persisted credentials'
)
catalog_tests = catalog_steps.find { |step| step['run'].to_s.include?('test_update_plugin_catalog.py') && step['run'].to_s.include?('test_sync_plugin_catalog_pr.py') }
catalog_refresh = catalog_steps.find { |step| step['run'].to_s.include?('update_plugin_catalog.py') && step['run'].to_s.include?('docs/plugins/index.json') }
catalog_pr_sync = catalog_steps.find { |step| step['run'].to_s.include?('sync_plugin_catalog_pr.py --catalog docs/plugins/index.json --base master --branch chore/update-plugin-catalog') }
check(catalog_tests && catalog_refresh && catalog_pr_sync, 'update-plugin-catalog must test, refresh, and sync the plugin catalog')
check(
  catalog_refresh['run'].to_s.include?('--overrides .github/plugin-catalog-overrides.json') &&
    catalog_refresh['run'].to_s.include?('--no-published-fallback') &&
    catalog_refresh['run'].to_s.include?('--report "${{ runner.temp }}/plugin-catalog-refresh.json"') &&
    catalog_pr_sync['run'].to_s.include?('--overrides .github/plugin-catalog-overrides.json') &&
    catalog_pr_sync['run'].to_s.include?('--refresh-report "${{ runner.temp }}/plugin-catalog-refresh.json"'),
  'update-plugin-catalog must disable published fallback, pass overrides, and pass the refresh failure report to PR sync'
)
check(catalog_steps.index(catalog_tests) < catalog_steps.index(catalog_refresh), 'update-plugin-catalog must run unit tests before refreshing the catalog')
check(catalog_steps.index(catalog_refresh) < catalog_steps.index(catalog_pr_sync), 'update-plugin-catalog must refresh the catalog before syncing the PR')
[catalog_sync['env'], catalog_job['env'], catalog_refresh['env']].each do |env|
  env_hash = env || {}
  check(!env_hash.key?('GH_TOKEN') && !env_hash.key?('GITHUB_TOKEN'), 'update-plugin-catalog must not expose GitHub tokens while fetching third-party plugin repos')
end
check(catalog_pr_sync.dig('env', 'GH_TOKEN') == '${{ secrets.GITHUB_TOKEN }}', 'update-plugin-catalog must pass GITHUB_TOKEN only to the PR sync step')

check(jobs.fetch('upload').fetch('needs').to_set == (builds + ['lint']).to_set, 'Publishing must wait for every validation job')
check(jobs.fetch('upload').fetch('if') == "startsWith(github.ref, 'refs/tags/')", 'Publishing must remain tag-only')
publishers = jobs.select { |_, job| job.fetch('steps').any? { |step| step.fetch('uses', '').start_with?('r0adkll/upload-google-play@') } }
check(publishers.keys.to_set == %w[upload publish-google-play].to_set, 'Only tag releases and the explicit manual target may publish to Google Play')

play = jobs.fetch('publish-google-play')
check(play.fetch('if') == "github.event_name == 'workflow_dispatch' && inputs.target == 'google-play'", 'Manual Google Play publishing must require an explicit target')
check(Array(play.fetch('needs')) == ['lint'], 'Manual Google Play publishing must pass lint without waiting for other platforms')
check(play.dig('env', 'BUILD_NUMBER') == '${{ github.run_number }}', 'Manual Google Play builds must retain the Android release run counter')
check(!play.fetch('env').key?('BUILD_VERSION'), 'Manual Google Play builds must use fdroid.properties instead of a branch name')
check(workflow.dig('concurrency', 'cancel-in-progress') == "${{ inputs.target != 'google-play' }}", 'Manual Google Play publishing must not be canceled by a newer run')
check(workflow.dig('concurrency', 'group').include?("inputs.target == 'google-play' && github.run_id || github.ref"), 'Manual Google Play workflows must not replace each other in the pending queue')
check(play.fetch('concurrency') == jobs.fetch('upload').fetch('concurrency') && play.dig('concurrency', 'cancel-in-progress') == false, 'Tag and manual Google Play publishing must serialize edits without cancellation')
check(play.dig('concurrency', 'queue') == 'max', 'Multiple waiting Google Play uploads must queue instead of replacing a pending tag release')
play_commands = commands(play)
%w[allTests :app:check :app:lint :app:bundleRelease].each do |task|
  check(play_commands.include?(task), "Manual Google Play publishing must retain #{task}")
end
android_regressions = jobs.fetch('build-linux').fetch('steps').find { |step| step.fetch('uses', '').start_with?('reactivecircus/android-emulator-runner@') }
check(play.fetch('steps').include?(android_regressions), 'Manual Google Play publishing must retain Android UI regressions')
publish = jobs.fetch('upload').fetch('steps').find { |step| step.fetch('uses', '').start_with?('r0adkll/upload-google-play@') }
check(play.fetch('steps').last == publish && publish.dig('with', 'track') == 'internal', 'Manual Google Play publishing must reuse the internal-track release configuration')

credentials = play.fetch('steps').find { |step| step.dig('env', 'SERVICE_ACCOUNT_JSON') }
required_secrets = %w[ALIAS KEY_PASSWORD KEY_STORE_PASSWORD SIGNING_KEY GOOGLE_SERVICES SERVICE_ACCOUNT_JSON]
check(credentials && credentials.fetch('env').keys.to_set == required_secrets.to_set, 'Manual Google Play builds must provide signing, Firebase, and upload credentials')
Dir.mktmpdir('flare-google-play-credentials') do |fixture|
  Dir.mkdir(File.join(fixture, '.github'))
  signer = File.join(fixture, '.github/apply_signing.sh')
  File.write(signer, "#!/bin/sh\ntouch signing-applied\n")
  File.chmod(0755, signer)
  marker = File.join(fixture, 'signing-applied')
  env = required_secrets.to_h { |name| [name, 'test-credential'] }
  _, _, status = Open3.capture3(env, 'bash', '-e', '-c', credentials.fetch('run'), chdir: fixture)
  check(status.success? && File.exist?(marker), 'Complete Google Play credentials must reach the signing step')
  File.delete(marker)
  required_secrets.each do |name|
    stdout, _, status = Open3.capture3(env.merge(name => ''), 'bash', '-e', '-c', credentials.fetch('run'), chdir: fixture)
    check(!status.success? && stdout.include?("#{name} is not set") && !File.exist?(marker), "Missing #{name} must fail before signing or building a fallback variant")
  end
end

{ 'build-ios' => 'iosSimulatorArm64', 'build-macos' => 'macosArm64' }.each do |id, target|
  steps = jobs.fetch(id).fetch('steps')
  test = steps.find { |step| step.fetch('run', '').include?("./gradlew #{target}Test ") }
  check(test && test.fetch('run').include?('--no-daemon'), "#{target} tests must run in the app job with an independent JVM")
  build = steps.index { |step| step.fetch('run', '').match?(/xcodebuild build-for-testing|:apple-shared:compileKotlinMacosArm64/) }
  check(build && steps.index(test) < build, "#{target} tests must populate library outputs before the app build")
  reports = steps.find { |step| step.dig('with', 'name') == "apple-#{target}-test-reports" }
  check(reports && reports['if'] == 'always()', "#{target} reports must remain available after failures")
  check(reports.dig('with', 'path').lines.map(&:strip).to_set == %w[**/build/test-results/** **/build/reports/tests/**].to_set, "#{target} reports must retain test results and HTML reports")
end

macos_job = jobs.fetch('build-macos')
check(macos_job.fetch('timeout-minutes') >= 240, 'macOS job timeout must allow uncached Release framework links')
macos = macos_job.fetch('steps')
compile = macos.find { |step| step.fetch('run', '').include?(':apple-shared:compileKotlinMacosArm64') }
link_debug = macos.find { |step| step.fetch('run', '').include?(':apple-shared:linkDebugFrameworkMacosArm64') }
link_release = macos.find { |step| step.fetch('run', '').include?(':apple-shared:linkReleaseFrameworkMacosArm64') }
check(compile && link_debug && link_release, 'Compile native libraries before linking Debug (PR) and Release (push/tag) frameworks')
check(macos.index(compile) < macos.index(link_debug) && macos.index(compile) < macos.index(link_release), 'Compile native libraries before linking in a separate step')
check(link_debug['if'] == "github.event_name == 'pull_request'" && link_release['if'] == "github.event_name != 'pull_request'", 'macOS Debug and Release framework links must be mutually exclusive')
check([compile, link_debug, link_release].all? { |step| step.fetch('run').include?('--no-daemon') }, 'Native library compilation and framework linking must use fresh JVMs')

linux_steps = jobs.fetch('build-linux').fetch('steps')
android_reports = linux_steps.find { |step| step.dig('with', 'name').to_s.start_with?('android-ui-test-reports') }
check(android_reports && android_reports['if'] == 'failure()', 'Linux Android UI regressions must upload reports on failure')

android_emulator_script = android_regressions.dig('with', 'script').to_s
emulator_lines = android_emulator_script.lines.map(&:strip).reject(&:empty?)
check(
  emulator_lines.size == 1 && emulator_lines.first == 'bash .github/scripts/run_android_ui_regressions.sh',
  'android-emulator-runner must invoke .github/scripts/run_android_ui_regressions.sh as a single line'
)
emulator_lines.each do |line|
  _, _, status = Open3.capture3('sh', '-n', '-c', line)
  check(status.success?, "Each android-emulator-runner script line must be valid under sh -c: #{line}")
end

android_script_path = File.join(root, '.github/scripts/run_android_ui_regressions.sh')
check(File.exist?(android_script_path) && File.executable?(android_script_path), 'Android UI regression wrapper script must exist and be executable')
_, _, bash_syntax_status = Open3.capture3('bash', '-n', android_script_path)
check(bash_syntax_status.success?, 'Android UI regression wrapper script must pass bash -n')
android_script = File.read(android_script_path)

Dir.mktmpdir('flare-android-ui-regressions') do |fixture|
  gradlew = File.join(fixture, 'gradlew')
  log_file = File.join(fixture, 'invocations.log')
  stop_file = File.join(fixture, 'stop.log')
  File.write(gradlew, <<~SH)
    #!/usr/bin/env bash
    set -eu
    if [ "${1:-}" = "--stop" ]; then
      echo "stop" >> "#{stop_file}"
      exit 0
    fi
    echo "$1" >> "#{log_file}"
    if [ "${FAIL_APP:-0}" = "1" ] && [ "$1" = ":app:connectedDebugAndroidTest" ]; then
      mkdir -p "#{fixture}/app/build/outputs/androidTest-results/debug"
      cat > "#{fixture}/app/build/outputs/androidTest-results/debug/TEST-fake.xml" <<'XML'
    <testsuite name="FakeSuite" tests="1" failures="1">
      <testcase classname="dev.dimension.flare.FakeTest" name="fakeCase">
        <failure message="boom">stack</failure>
      </testcase>
    </testsuite>
    XML
      exit 1
    fi
  SH
  File.chmod(0755, gradlew)

  stdout, _, fail_status = Open3.capture3({ 'FAIL_APP' => '1' }, 'bash', android_script_path, chdir: fixture)
  check(!fail_status.success?, 'Android UI regression wrapper must exit non-zero when tests fail')
  check(stdout.include?('::error::dev.dimension.flare.FakeTest.fakeCase: boom'), 'Android UI regression wrapper must emit ::error:: annotation on failure')
  check(File.exist?(stop_file) && File.read(stop_file).include?('stop'), 'Android UI regression wrapper must stop Gradle daemon on failure')

  File.delete(log_file)
  File.delete(stop_file)
  _, _, ok_status = Open3.capture3({ 'FAIL_APP' => '0' }, 'bash', android_script_path, chdir: fixture)
  check(ok_status.success?, 'Android UI regression wrapper must exit zero when tests succeed')
  check(
    File.read(log_file).lines.map(&:strip) == %w[:app:connectedDebugAndroidTest :compose-ui:connectedAndroidDeviceTest],
    'Android UI regression wrapper must run :app before :compose-ui on success'
  )
  check(File.exist?(stop_file) && File.read(stop_file).include?('stop'), 'Android UI regression wrapper must stop Gradle daemon on success')
end

android = commands(jobs.fetch('build-linux'))
classes = android_script.match(/-Pandroid\.testInstrumentationRunnerArguments\.class=([^\s]+)/)[1].split(',')
expected_classes = %w[
  dev.dimension.flare.ui.screen.settings.ProxySettingsContentTest
  dev.dimension.flare.ui.screen.settings.PluginManagementMenuTest
  dev.dimension.flare.ui.screen.settings.PluginExtensionScreenTest
  dev.dimension.flare.common.WebViewProxyTest
  dev.dimension.flare.ui.screen.gallery.GalleryDetailScreenTest
  dev.dimension.flare.ui.screen.media.ImageTranslationErrorDialogTest
  dev.dimension.flare.ui.screen.media.ImageLoadingIndicatorTest
  dev.dimension.flare.ui.component.status.PostAppearanceTest#profileTabsStaySelectedWhenTheLastPageIsRemoved
]
check(classes.to_set == expected_classes.to_set, 'The combined Android invocation must select the expected regressions')
check(android_script.scan(':app:connectedDebugAndroidTest').size == 1, 'App Android regressions must use one instrumentation invocation')
playback = android_script.lines.find { |line| line.include?(':compose-ui:connectedAndroidDeviceTest') }
check(playback&.include?('-Pandroid.testInstrumentationRunnerArguments.class=dev.dimension.flare.ui.component.SurfaceBindingManagerTest'), 'Android CI must run the playback foreground regression in its owning module')
check(android.include?('-x wasmJsBrowserTest'), 'Linux unit tests must keep Wasm execution excluded')
# Web CI is temporarily disabled.
# web = commands(jobs.fetch('build-web'))
# %w[:web-shared:wasmJsTest :shared:wasmJsBrowserTest].each do |task|
#   check(web.include?(task), "The Web job must retain #{task}")
# end
# check(web.include?("--tests '*ProxyEngineCapabilitiesTest*'"), 'The shared browser proxy regression must remain selected')

ios = commands(jobs.fetch('build-ios'))
expected_selectors = %w[
  TimelineControllerTests/ProxyPlaybackLifecycleTests
  TimelineControllerTests/ProxyImageLifecycleTests
  TimelineControllerTests/WebViewProxyTests
  TimelineControllerTests/LoginCookieSnapshotTests
  TimelineControllerTests/UgoiraPlaybackTests
  TimelineControllerTests/VideoControlViewTests
  TimelineControllerTests/ProfileTimelinePagerTests
  TimelineControllerTests/TimelineControllerIntegrationTests/testSingleMediaLimitUsesStableWindowAndEmbeddedViewportGeometry
  TimelineControllerTests/TimelineControllerIntegrationTests/testViewportHeightChangeResizesSingleMediaAndPreservesReadingPosition
  TimelineControllerTests/TimelineControllerIntegrationTests/testSingleMediaLimitSwitchKeepsReadingPosition
  TimelineControllerTests/TimelineControllerIntegrationTests/testLongPostExpandsDownwardFromItsPreview
  TimelineControllerTests/TimelineControllerIntegrationTests/testContentWarningRevealsTextDownward
  TimelineControllerTests/TimelineControllerIntegrationTests/testLongPostExpansionKeepsTimelineColumns
  TimelineControllerTests/TimelineControllerIntegrationTests/testReboundTimelineCellUsesTheMatchingCachedHeight
  TimelineControllerTests/TimelineControllerIntegrationTests/testExpandedHeightCanLayOutTheCurrentRowWithoutBeingReusedByAnotherCell
  TimelineControllerTests/TimelineControllerIntegrationTests/testDetailAccessoryReusesItsHostUntilTheSelectedFilterChanges
  TimelineControllerTests/TimelineControllerIntegrationTests/testDetailTabsFollowThePostWhileCommentsAreLoading
  TimelineControllerTests/TimelineControllerIntegrationTests/testSortingCommentsKeepsTheMeasuredHeightOfAStillLoadedComment
  TimelineControllerTests/TimelineControllerIntegrationTests/testSortingCommentsDiscardsTheExpandedHeightOfAnOffscreenComment
  TimelineControllerTests/TimelineControllerIntegrationTests/testGalleryProgrammaticRefreshAtTopDoesNotJumpUpwardAfterFinishing
  TimelineControllerTests/TimelineControllerIntegrationTests/testGalleryInitialLoadingToLoadedDoesNotStartRefreshOrShiftUpward
  TimelineControllerTests/TimelineControllerIntegrationTests/testGalleryDeferredSnapshotsFlushWithoutLayoutPassWhenRefreshEnds
  TimelineControllerTests/RichTextUIViewTests/testPlainCommentReusesItsLabelWhenTheTextIsReplaced
  TimelineControllerTests/TimelineRefreshAnimationTests
  TimelineControllerTests/FlareTextColorTests
  TimelineControllerTests/FlareTextColorIntegrationTests
  TimelineControllerTests/DateTimeTextTests
  TimelineControllerTests/LocalizationFallbackTests
  TimelineControllerTests/StatusShareTests
  TimelineControllerTests/TimelineMediaPreviewTests/testSwiftUIMediaKeepsItsInitialHeightWhenLazyRowsAppearAndReturn
  TimelineControllerTests/TimelineMediaPreviewTests/testSwiftUIMediaIgnoresPlaybackViewportAndChromeInsetsButRespondsToResize
  iOSTests/VideoPlaybackSessionTests
  iOSTests/LivePhotoExportTests
  iOSTests/MediaPlaybackMemoryTests
  iOSTests/TimelinePlaybackCoordinatorTests
  iOSTests/MediaTransferCancellationTests
  iOSTests/ProfileTabSelectionTests
  iOSTests/StateViewTests
  iOSTests/TimelineCollectionViewTests/testRefreshCollapseAppliesAPendingPrependBookmarkBeforeAnimating
  iOSTests/TimelineCollectionViewTests/testUnrevealedBeginRefreshingAtTopDoesNotShiftContentWhenEnding
  iOSTests/TimelineCollectionViewTests/testSlightTopOverscrollBeginRefreshingDoesNotShiftContentWhenEnding
  iOSTests/TimelineCollectionViewTests/testSnapshotDeferralEndedFiresWhenNonAnimatingRefreshEndCompletes
  MediaViewerInteractionTests/TimelineMediaScrollTests
  MediaViewerInteractionTests/MediaViewerInteractionTests/testVideoSummaryControlsStayBelowGrabberWithZeroHeightProposal
  MediaViewerInteractionTests/MediaViewerInteractionTests/testTranslationErrorDetailsAreOnlyAccessibleFromFailureAlertWithPost
  MediaViewerInteractionTests/MediaViewerInteractionTests/testTranslationErrorDetailsAreOnlyAccessibleFromFailureAlertWithoutPost
]
check(ios.scan(/-only-testing:([^\s]+)/).flatten.to_set == expected_selectors.to_set, 'iOS CI must select the expected regressions')
check(ios.scan('xcodebuild build-for-testing').size == 1, 'iOS regression targets must be built once')
check(ios.scan('xcodebuild test-without-building').size == 3 && !ios.match?(/xcodebuild test\s/), 'iOS regressions must reuse the built products')
check(ios.scan('-scheme CI-iOS').size == 5, 'iOS builds and tests must use the same scheme')
check(ios.scan('-derivedDataPath build/DerivedData').size == 5, 'iOS builds and tests must use the same products directory')
check(ios.include?('xcodebuild -resolvePackageDependencies') && ios.include?('-disableAutomaticPackageResolution'), 'iOS builds must resolve Swift packages with retry before building')

targets = project.fetch('targets')
owners = targets.select { |_, target| Array(target['preBuildScripts']).any? { |script| script['name'] == 'Compile Kotlin' } }.keys
check(owners == ['FlareAppleCore'], 'FlareAppleCore must be the sole Kotlin framework build owner')
%w[iOS macOS FlareAppleUI iOSTests TimelineControllerTests MediaViewerInteractionTests].each do |name|
  pending = [name]
  visited = Set.new
  until pending.empty?
    current = pending.shift
    next unless visited.add?(current)
    pending.concat(Array(targets.fetch(current)['dependencies']).map { |dependency| dependency['target'] }.compact)
  end
  check(visited.include?('FlareAppleCore'), "#{name} must wait for the Kotlin framework owner")
end
controller_deps = Array(targets.dig('TimelineControllerTests', 'dependencies')).select { |d| %w[FlareAppleCore FlareAppleUI].include?(d['target']) }
check(controller_deps.all? { |d| d['link'] == false && d['embed'] == false }, 'TimelineControllerTests must not duplicate static frameworks already linked by its Flare test host')
schemes = project.fetch('schemes')
check(schemes.dig('CI-iOS', 'test', 'targets').to_set == (schemes.dig('iOS', 'test', 'targets') + ['TimelineControllerTests']).to_set, 'The CI scheme must compile all original iOS test targets')
check(!File.read(File.join(root, '.github/workflows/android.yml')).include?('enableReleaseBinaryCache=true'), 'Release binary caching must stay disabled')
check(!File.read(File.join(root, 'apple-shared/build.gradle.kts')).include?('-Xauto-cache-from'), 'Release project auto-caching must stay disabled')

puts 'CI contracts passed: automatic triggers, dispatch targets, release gates, regression coverage, and one Kotlin framework owner'
