namespace HabitRaid.Api.Modules.Raids.Domain;

// Challenge versions evolve independently from the legacy boss and player growth tables.
internal sealed record RaidChallenge(int Version, string Difficulty, int NightDamage,
    int ExperiencePercent, int InspirationPercent, int MaxStacks)
{
    internal const string Objective = "timed-contribution";
}
