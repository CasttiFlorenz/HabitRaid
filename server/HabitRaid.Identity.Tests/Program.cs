await HabitRaid.Identity.Tests.RegistrationTests.RunAsync();
await HabitRaid.Identity.Tests.LoginSessionTests.RunAsync();
HabitRaid.Identity.Tests.SquadCreationTests.Run();
HabitRaid.Identity.Tests.SquadInvitationTests.Run();

namespace HabitRaid.Identity.Tests
{
    internal static class Check
    {
        public static void That(bool condition, string scenario)
        {
            if (!condition)
                throw new InvalidOperationException(scenario);
        }
    }
}
