using HabitRaid.Api.Modules.Raids.Domain;
using HabitRaid.Api.Persistence;
using Microsoft.EntityFrameworkCore;

namespace HabitRaid.Api.Modules.Raids.Infrastructure;

internal sealed class RaidDefinition
{
    public required RaidTemplate Template { get; init; }
    public required RaidRuleVersion Rules { get; init; }
    public required RaidBossRule Boss { get; init; }
}

internal sealed class RaidCatalog(HabitRaidDbContext db)
{
    private IQueryable<RaidDefinition> Definitions =>
        from rule in db.RaidRuleVersions.AsNoTracking()
        join template in db.RaidTemplates on rule.RaidTemplateId equals template.Id
        join boss in db.RaidBossRules.Include(b => b.Difficulties) on rule.RaidBossRuleId equals boss.Id
        select new RaidDefinition { Template = template, Rules = rule, Boss = boss };

    public Task<List<RaidDefinition>> ListAvailableAsync(CancellationToken ct) =>
        Definitions.Where(x => x.Template.Enabled && !db.RaidRuleVersions.Any(other =>
            other.RaidTemplateId == x.Template.Id && other.Version > x.Rules.Version))
            .OrderBy(x => x.Template.Code).ToListAsync(ct);

    public Task<RaidDefinition?> FindAsync(Guid templateId, int version, CancellationToken ct) =>
        Definitions.SingleOrDefaultAsync(x => x.Template.Id == templateId && x.Rules.Version == version, ct);
}
