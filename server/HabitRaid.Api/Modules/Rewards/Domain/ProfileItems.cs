namespace HabitRaid.Api.Modules.Rewards.Domain;

public sealed class UserProgress
{
    public Guid AccountId { get; init; }
    public int Level { get; set; } = 1;
    public long Experience { get; set; }
    public string? EquippedFrameId { get; set; }
}

public sealed class UserItem
{
    public Guid AccountId { get; init; }
    public required string ItemId { get; init; }
}

internal sealed record ShowcaseItem(string Id, string Name, string Resource);

internal static class ProfileItems
{
    private static readonly ShowcaseItem DefaultFrame = new("default", "基础头像框", "frame_default");

    internal static ShowcaseItem Frame(string? id) => id switch
    {
        "tide" => new("tide", "潮汐", "frame_tide"),
        "leaf" => new("leaf", "新叶", "frame_leaf"),
        _ => DefaultFrame
    };

    internal static ShowcaseItem? Medal(string id) => id switch
    {
        "first" => new("first", "第一次打卡", "medal_first"),
        "streak" => new("streak", "七日坚持", "medal_streak"),
        _ => null
    };
}
