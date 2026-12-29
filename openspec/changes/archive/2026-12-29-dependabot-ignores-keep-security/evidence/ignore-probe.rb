# Setup: put version.rb and ignore_condition.rb from github.com/dependabot/dependabot-core at b6ba589ca30383994116ac28643e89a5012f81f6
# (common/lib/dependabot/version.rb, common/lib/dependabot/config/ignore_condition.rb) in core/, and a no-op sorbet-runtime.rb
# (type annotations only) in stub/. Argument: a JSON object of package name to `npm view <name> versions --json`.
# Runs dependabot-core's own IgnoreCondition (b6ba589ca) on our five rules, old and new form.
# For each: which published versions above the installed one it hides, in a version-update job and in a security job.
require "json"
$LOAD_PATH.unshift File.join(__dir__, "stub")
require "sorbet-runtime"
Dir[File.join(__dir__, "core", "version.rb")].each { |f| load f }
load File.join(__dir__, "core", "ignore_condition.rb")
module Dependabot
  Dependency = Struct.new(:name, :version, :package_manager)
  module Utils; def self.version_class_for_package_manager(*) = Dependabot::Version; end
end
V = "version-update:semver-"
RULES = [
  ["typescript", "5.9.3", ">=7", %w[major]],
  ["eslint", "9.39.3", ">=10", %w[major]],
  ["@eslint/js", "9.39.5", ">=10", %w[major]],
  ["js-yaml", "4.3.3", ">=5", %w[major]],
  ["react-grid-layout", "2.2.4", ">=2.3.0", %w[minor major]],
]
published = JSON.parse(File.read(ARGV[0]))
span = ->(a) { a.empty? ? "none" : "#{a.first} .. #{a.last} (#{a.size})" }
RULES.each do |name, installed, range, levels|
  dep = Dependabot::Dependency.new(name, installed, "npm_and_yarn")
  above = published[name].grep(/\A\d+\.\d+\.\d+\z/).map { |v| Gem::Version.new(v) }.select { |v| v > Gem::Version.new(installed) }.sort
  hidden = lambda do |cond, security|
    reqs = cond.ignored_versions(dep, security).map { |r| Gem::Requirement.new(r.split(",").map(&:strip)) }
    above.select { |v| reqs.any? { |r| r.satisfied_by?(v) } }.map(&:to_s)
  end
  old = Dependabot::Config::IgnoreCondition.new(dependency_name: name, versions: [range])
  new = Dependabot::Config::IgnoreCondition.new(dependency_name: name, update_types: levels.map { |l| V + l })
  puts "#{name}, installed #{installed}, #{above.size} newer stable versions"
  { "old: versions #{range}" => old, "new: update-types #{levels.join("+")}" => new }.each do |label, c|
    puts "  #{label}"
    puts "    version updates hidden:  #{span.(hidden.(c, false))}"
    puts "    security updates hidden: #{span.(hidden.(c, true))}"
  end
  only = ->(a, b) { (hidden.(a, false) - hidden.(b, false)) }
  puts "  held by old only: #{span.(only.(old, new))}; held by new only: #{span.(only.(new, old))}"
end
